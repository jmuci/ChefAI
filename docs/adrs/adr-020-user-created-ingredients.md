# ADR 020 – User-Created Ingredients

**Date:** December 2026
**Status:** Accepted and implemented (December 2026): backend [Chef.ai_Backend#148](https://github.com/jmuci/Chef.ai_Backend/pull/148),
Android [#380](https://github.com/jmuci/ChefAI/pull/380), web [chefai-web#53](https://github.com/jmuci/chefai-web/pull/53)
**Author:** Claude (Opus 5.5), on behalf of Jose Mucientes
**Related:** [#105](https://github.com/jmuci/ChefAI/issues/105) (ingredients part only), [#101](https://github.com/jmuci/ChefAI/issues/101),
[#338](https://github.com/jmuci/ChefAI/issues/338) (closed), [ADR-006](adr-006-sync-protocol.md) (sync protocol),
[ADR-010](adr-010-client-side-recipe-scraping.md) (URL import), [ADR-014](adr-014-households.md) (households)

---

## Context

A recipe ingredient is a row in `recipe_ingredients` (`recipe_id`, `ingredient_id`, `quantity`, `unit`) that points
at a row in `ingredients`. On the server, `ingredients` is a seeded catalogue of 1079 rows, and the push rejects any
recipe that references an id outside it (`INGREDIENT_NOT_FOUND`, `SyncService.kt:1082`).

Each client handles an ingredient that isn't in the catalogue differently:

| Client | What happens today |
|---|---|
| Android editor and URL import | Creates a local `ingredients` row with a new UUIDv7, `PENDING` forever. `SyncOrchestrator.buildSyncRecipeDto` leaves that ref out of the push, so the recipe syncs **without** it while the header says "Synced" |
| Web editor | Blocks saving: "Pick an ingredient from the list." |
| Web URL import | Asks the user to pick the closest match or remove the line |
| Web recipe page | Drops any ingredient whose id isn't in `referenceData` |

QA on 2026-12-06 imported BBC Good Food's "Easy pancakes" on Android: the server copy kept 2 of 6 ingredients
(Plain Flour, Milk) and lost "large eggs", the oil, lemon wedges and caster sugar. The web, other household
members' phones and their shopping lists see the 2-ingredient version. URL import is a headline flow, and almost
every imported recipe has at least one line that isn't in the catalogue.

Constraints:

- **Offline-first** (ADR-006): an ingredient must be creatable offline and sync later, like a recipe.
- **Household sharing** (ADR-014): a member who sees a shared plan must get the names of the ingredients its recipes
  use, and the shopping list must build from them (keys match across clients since F1).
- **Pull reference data is global today**: `queryIngredients` (`PostgresSyncRepository.kt:424`) returns every
  `ingredients` row changed since the cursor, plus the ones the pulled recipes reference. Without scoping, one user's
  private ingredient names would be sent to every other user and show up in their autocomplete.
- **The catalogue stays curated**: allergens and source classification hang off catalogue rows, and catalogue
  search should not fill up with other people's free text.

## Options

### A. Raw text on the recipe line (what #105 sketched)

`recipe_ingredients` gains `raw_text`, `ingredient_id` becomes nullable, and the primary key moves from
(`recipe_id`, `ingredient_id`) to a line id or position.

- \+ Matches how recipe sites write ingredients; no ingredient rows to sync.
- − Changes the primary key in Room and Postgres, plus every consumer of `ingredient_id`: shopping-list builder and
  item keys (F1), unit conversion (ADR-013), allergens, autocomplete, the push validation, web rendering. Every
  client has to handle "line without an ingredient".
- − Two shapes for one concept (catalogue line versus text line) everywhere, forever.

### B. User-owned rows in `ingredients` (recommended)

Keep the model and let a client create an `ingredients` row, the same way it already does locally. The server stores
it as a **user** ingredient owned by the pusher, separate from the catalogue by a column, not by a table.

- \+ No primary-key change. Room's schema doesn't change at all, because the device already stores these rows.
- \+ The shopping list, units, autocomplete and web rendering already work from `ingredient_id` plus `displayName`.
- \+ Additive on the wire: a new optional field, and older apps keep working.
- − Needs scoping so user rows don't leak through the pull's reference-data delta or the catalogue search.
- − Two users who type "large eggs" get two rows. That's fine for the MVP: no canonical matching, as #105 says.

### C. Server matches names to the catalogue

The server maps unknown names to the nearest catalogue ingredient.

- − Silently changes what the user wrote ("sunflower or vegetable oil" becomes "Sunflower Oil"), and still needs B
  for anything that doesn't match.

## Decision: B, user-owned ingredient rows

### 1. Server schema

```sql
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS origin   TEXT NOT NULL DEFAULT 'CATALOG';  -- 'CATALOG' | 'USER'
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS owner_id UUID NULL REFERENCES users(uuid) ON DELETE SET NULL;
CREATE INDEX IF NOT EXISTS ingredients_owner_id ON ingredients(owner_id) WHERE owner_id IS NOT NULL;
```

`origin`, not `owner_id IS NULL`, marks the catalogue, so a user row keeps `USER` after its owner deletes their
account (`owner_id` becomes NULL; the row stays while other recipes reference it).

### 2. Push: a ref carries its name

`SyncRecipeIngredient` gains an optional `displayName`:

```kotlin
data class SyncRecipeIngredient(val ingredientId: String, val quantity: Double, val unit: String,
                                val displayName: String? = null)   // new, optional
```

For each ref, inside the recipe's transaction:

- Id in `ingredients` → link it, as today. Never update the existing row: catalogue rows are read-only to clients, and
  a user row keeps the name it was created with.
- Id unknown, `displayName` present and valid (trimmed, 1–200 chars, no control characters via `InputValidator`) →
  insert `origin = USER`, `owner_id = caller`, then link it.
- Id unknown, no `displayName` → `INGREDIENT_NOT_FOUND`, as today.

The client sends `displayName` only for refs whose local row is `PENDING`. On `accepted`, it marks those rows
`SYNCED`.

### 3. Pull and reads: user rows travel only with the recipes that use them

- The `since` delta in `queryIngredients` returns `origin = CATALOG` rows only. A user row is sent only through the
  "referenced by a pulled recipe" id set, which already exists for the recipe-gap logic. A household member's plan
  therefore brings the names its recipes need, and nothing else.
- `GET /api/v1/recipes/{id}` already builds `referenceData.ingredients` from the recipe's own ids, so the web recipe
  page and editor get the names with no change.
- Catalogue search (`GET /api/v1/ingredients?q=`) returns `CATALOG` rows plus the caller's own `USER` rows.

### 4. Android

- `SyncRecipeIngredientDto.displayName` (optional). `buildSyncRecipeDto` stops dropping `PENDING` refs and sends them
  with their name instead. On accept, mark the ingredient rows `SYNCED`.
- **Repair existing data, once:** re-mark `PENDING` every live recipe that is `SYNCED` locally but references a
  `PENDING` ingredient, **without** touching `updatedAt`. The server's LWW rejects only an *older* `updatedAt`
  (`SyncService.kt:216`), so an unchanged recipe is accepted and gains its missing ingredients. If the recipe was
  edited elsewhere since, the server copy wins and the device pulls it, which is today's behaviour. This is a
  data-only Room migration (no schema change) or a one-shot flag; see open question 2.
  - *Amended in PR 2:* "without touching `updatedAt`" doesn't hold. After an accept the device stores the server's
    accept time while the server keeps the device's edit time, so a device clock running ahead leaves the local
    stamp behind and the resend loses LWW (seen on an emulator 6 s ahead). The migration (20→21) moves `updatedAt`
    forward 5 minutes instead. An edit made elsewhere within 5 minutes of the last push would be overwritten; later
    ones still win.
- No Room schema change.

### 5. Web

- Editor: "Add “<text>” as a new ingredient" when the search has no exact match. It mints a UUIDv7 and pushes it with
  `displayName`. The "Pick an ingredient from the list" validation goes away.
  - *Amended in PR 3:* adding is an explicit pick, so a typed name that wasn't picked or added still blocks saving
    ("Pick an ingredient from the list, or add it as new."). Saving free text would turn a half-typed "tomat", or a
    catalogue name the user didn't click, into a new ingredient. Android saves free text, so the clients differ on
    purpose. The id is minted at save time with `randomUUID` (v4), like the web's recipe and step ids; the server
    accepts any UUID. New names are capped at 100 characters (the server allows 200).
- Import: unmatched lines become new ingredients instead of blocking the save. Picking a catalogue match stays
  possible.

### Out of scope

Tags and labels (the rest of #105), ingredient normalization or merging, allergen detection for user ingredients,
renaming an ingredient after creation, and moderation of names (they are visible only to people who can already see
the recipe).

## Consequences

- Imported and hand-written recipes keep every ingredient on every client. The "Synced" header stops hiding a
  partial push for ingredients.
- **Public API change:** an additive, optional field in the push contract, plus new semantics for unknown ids that
  carry a name. Older apps keep sending no name and keep today's behaviour.
- **Schema change:** server only (two columns and an index); none in Room.
- Deploy order: backend first, then Android and web. A new client against an old server would hit
  `INGREDIENT_NOT_FOUND` on the whole recipe, so the Android release must not ship before the backend.
- Duplicates by name across users are accepted. Normalization can come later by mapping user rows onto catalogue
  rows, without changing this contract.

## Open questions

1. **Autocomplete on Android** lists every local ingredient row, including user rows that arrived with someone
   else's shared recipe. Keep that (it helps households reuse names), or filter to catalogue plus own rows (needs an
   `ownerId` or `origin` column in Room, which would be a schema change)? Proposed: keep it for the MVP.
   **Resolved:** kept.
2. **Repair mechanism:** a Room migration that runs SQL only (version bump, no schema change) versus a DataStore flag
   checked at sync start. Proposed: the migration, since it runs exactly once and is covered by the migration tests.
   **Resolved:** the migration (20→21), with the `updatedAt` nudge described in §4.
3. **Account deletion:** with `ON DELETE SET NULL`, a deleted user's ingredient names stay while someone else's
   recipe references them. Proposed: also delete that user's `USER` rows that nothing references, inside
   `AccountDeletionRepository`. **Resolved:** done in the backend PR.

## Implementation plan

| # | Repo | Change | Depends on |
|---|---|---|---|
| 1 | Backend | Columns and index; push creates `USER` rows from `displayName`; `since` delta and catalogue search scoped; account-deletion cleanup; integration tests on `chefai_test` | — |
| 2 | Android | DTO field; send `PENDING` refs with names; mark accepted rows `SYNCED`; one-time repair; unit tests (orchestrator, mapper) plus migration test | 1 deployed |
| 3 | Web | Free-text "Add as new ingredient" in editor and import; push with `displayName`; vitest and e2e | 1 deployed |

PRs 2 and 3 are independent of each other.
