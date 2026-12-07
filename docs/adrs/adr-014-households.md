# ADR 014 – Households: Shared Meal Plans & Grocery Lists

**Date:** September 2026
**Status:** Accepted (Android side landing incrementally — see Status below)
**Author:** Claude (Sonnet 5), on behalf of Jose Mucientes
**Related:** [ADR-006](adr-006-sync-protocol.md), [ADR-007](adr-007-anonymous-first.md),
[ADR-008](adr-008-data-handling-across-sessions.md),
`docs/archive/prompts/households-android-prompt.md`, `docs/archive/prompts/households-backend-prompt.md`

---

## Context

Every row in ChefAI is scoped to a single user — `recipes.creator_id`, `meal_plans.user_id`, and
every sync query filters `= userId`. Households let a family or flatshare share **one meal plan and
its grocery list**, editable by everyone in it.

Two things constrain the answer:

1. **Re-owning existing data is off the table.** Migrating `meal_plans` (or worse, `recipes`) to
   household ownership would be a large, hard-to-reverse change to a sync protocol already in
   production. Sharing has to be a layer added on top, not a rewrite of what's underneath.
2. **The grocery list has no sync path at all today.** `shopping_list_checks` is deliberately
   local-only (same pattern as the meal-plan cooked toggle) — there is no field for it in the sync
   payload. Sharing a list means building that path from nothing, on both client and server.

The full design — including the backend half — lives in
`docs/archive/prompts/households-backend-prompt.md` and `docs/archive/prompts/households-android-prompt.md`; this
ADR records the decisions those prompts commit to, for anyone who lands in this code without having
read either.

---

## Decision 1: Sharing is a scope layer, not an ownership migration

`recipes.creator_id` never changes. Three new tables (`households`, `household_members`,
`household_invites`) and one nullable `meal_plans.householdId` are the entire schema surface. A plan
with `householdId == null` behaves exactly as it does today — sharing is opt-in per plan, not a
mode switch on the account.

A recipe assigned to a shared plan's day becomes visible to members through the backend sync
protocol's existing **gap clause** (the same union pattern that already keeps an old tag reachable
when a newer recipe references it) — never by changing the recipe's `privacy`, and never by
re-owning it. A user's recipe library, search results, and bookmarks are **not** shared and are not
touched by this feature at all.

## Decision 2: Household membership lives on `UserSession.Authenticated`, not a parallel state

```kotlin
data class Authenticated(
    val user: User,
    val authToken: AuthToken,
    val household: AuthenticatedHousehold? = null,
) : UserSession()

data class AuthenticatedHousehold(val householdId: UUID, val role: HouseholdRole)
```

Every existing `when (session)` call site keeps compiling untouched, and "no household yet" is
simply `household == null` rather than a fourth session state or a second `StateFlow` that could
drift out of sync with the first. A user belongs to **at most one household** — enforced by a DB-level
partial unique index on the backend, not just a UI convention — so there is no active-household
switcher anywhere in this app.

## Decision 3: Household CRUD is plain REST, not the sync protocol

Create/rename/delete a household, create/accept/decline an invite, and remove/leave a member are
authorization operations, not offline-editable data with a dirty queue. They go through a direct
Ktor `HouseholdApiService`, the same shape as `AuthApiService` — no `syncState`, no push/pull.

The local `households` / `household_members` / `household_invites` tables
([`HouseholdEntity`](../../app/src/main/java/com/tenmilelabs/chefai/core/data/local/room/HouseholdEntity.kt),
[`HouseholdMemberEntity`](../../app/src/main/java/com/tenmilelabs/chefai/core/data/local/room/HouseholdMemberEntity.kt),
[`HouseholdInviteEntity`](../../app/src/main/java/com/tenmilelabs/chefai/core/data/local/room/HouseholdInviteEntity.kt))
are a **read-through cache**: wholesale deleted and reinserted on every refresh, the same idiom
`meal_plan_days` already uses for a plan's days. There is deliberately no local foreign key from
`meal_plans.householdId` to `households.uuid` — a real FK would either cascade-delete plans on every
refresh or block the refresh outright, exactly why `meal_plan_days.dinnerRecipeId` also carries no
local FK.

**Consequence, accepted deliberately:** a member removed from a household keeps seeing stale local
membership (including a stale role) until the next successful refresh. This is fine only because the
client cache is never the security boundary — every mutation is re-authorized against the server's
own membership table regardless of what this device's cache still believes.

## Decision 4: `shopping_list_checks` becomes a `SyncableCrossRef`, not a `SyncableEntity`

Its primary key is the composite `(mealPlanId, itemKey)` — there is no single `uuid` identity for
`SyncableEntity` to attach to. `SyncableCrossRef` (already used by
[`BookmarkedRecipeEntity`](../../app/src/main/java/com/tenmilelabs/chefai/core/data/local/room/BookmarkedRecipeEntity.kt),
itself keyed on a composite `(userId, recipeId)`) is the existing interface for exactly this shape,
and is what this entity now implements.

An explicit `checked: Boolean` column is added rather than continuing to encode "checked" as "the row
exists" — a boolean survives becoming a synced, last-writer-wins field the way a row's mere presence
cannot (a delete and a "this device hasn't heard about it yet" are indistinguishable on the wire
otherwise). **Transitionally, this column has no consumer yet**: unticking an item still deletes the
row, exactly as before, until the sync wiring for a shared list lands in a later change. The schema
lands once, now, so that later change is additive rather than a second migration.

## Decision 5: The Room migration backfills existing rows as historical fact, not as new edits

Every pre-existing `shopping_list_checks` row is backfilled `checked = 1`, `syncState = 'SYNCED'`,
`updatedAt = checkedAt`. It is tempting to default new sync-tracking columns to `'PENDING'` so
nothing is "missed" — but a `PENDING` row is a promise to push it as if the user just ticked it,
which isn't true of a tick made months before this feature existed, and the server may not even
recognize the plan it belongs to as this device's to edit yet. The row stays a local fact until the
next real toggle marks it `PENDING` again.

---

## Decision 6: App Links host and token extraction

Invite links use `https://pocket-chef.app/invite?token=...` (*amended:* originally `chefai.app`) — matching the backend's default
`household.inviteBaseUrl` (`ktor-chefai`'s `Application.kt`), not a placeholder chosen
independently on the Android side.

`InviteLinkParser.extractToken` (`core/util/`) takes a plain `String`, not `android.net.Uri`,
parsed via `java.net.URI` — the same reason [`extractSharedRecipeUrl`] parses share-sheet text
that way rather than with the Android type: it keeps the parser unit-testable on the plain JVM,
with no Robolectric dependency. `MainActivity.consumeInviteIntent` converts `intent.data` to a
`String` at the one call site that has to. Wrong scheme, wrong host, wrong path, or a missing/blank
`token` query parameter all return `null` uniformly, mirroring `previewInvite`'s own "uniform 404"
precedent from A3 — the caller only needs to know "was there an invite here," not why not.

`MainActivity.consumeInviteIntent` mirrors the existing `consumeShareIntent` pattern exactly
(capture into `mutableStateOf`, clear the intent's data as it's read, call from both `onCreate` and
`onNewIntent`) rather than adopting Navigation-Compose's own deep-link machinery — one intent-entry
pattern in this codebase, not two.

**Manual verification** (matching `docs/sync-deep-dive.md`'s checklist style):

```
adb shell am start -W -a android.intent.action.VIEW -d "https://chefai.app/invite?token=abc" com.tenmilelabs.chefai
```

Verify: cold start (app not running), warm start (app backgrounded), and after `onNewIntent` while
the app is already foregrounded on some other screen — all three should land on the accept-invite
screen. Real device verification of the `https` App Link itself (not just the `am start` shortcut
above, which bypasses domain verification) additionally requires `assetlinks.json` to be live at
the real host — see the Consequences section below.

---

## Decision 7: Offline behaviour is last-writer-wins, not merged — sharing only changes who can trigger it

Nothing about offline handling is new for this feature; sharing only widens who can produce the
conflicts that were already possible for one user across two devices.

**Always available offline**, unaffected by household membership: viewing the shared plan and list
(Room is SSOT regardless of who else can see the same row), toggling grocery items (writes
`PENDING`, syncs on reconnect via the existing debounced mutation trigger), marking a meal cooked
(local-only, no sync field at all — see the "Meal Plans — Android UI" row in `CLAUDE.md`'s gap
table), and assigning a recipe to a day (already local-write + `requestMutationSync()`).

**Two members tick the same grocery item offline, then both reconnect:** ordinary last-writer-wins
on `SyncGroceryListItem.updatedAt`, identical to every other synced field in this codebase.
Whoever's push reaches the server second is rejected into that push's `conflicts` bucket — which,
unlike the recipe sync path, carries only the item's identifier (`mealPlanId`, `itemKey`), not the
winning value — so the loser's row stays `PENDING` and visually unchanged locally until its *next
pull* delivers the winning version and `applyPulledGroceryListItem`'s LWW check overwrites it. This
is a real, user-visible "my tick got undone" moment with no in-app explanation. It is documented
here plainly rather than designing a merge UI that doesn't exist — `SyncState.CONFLICT` remains
defined and unused, same as everywhere else.

**Two members edit the same day's recipe assignment:** identical mechanism, via
`MealPlanEntity.updatedAt` — already the behaviour for one user editing the same plan from two
devices (see `docs/sync-deep-dive.md` Scenario B). Sharing changes *who* can trigger it, never the
resolution rule.

**Deliberately not built:** presence indicators, edit locking, or any signal that another member is
looking at the same plan right now. The grocery list and meal plan behave, offline and under
conflict, exactly as a single user's own multi-device sync already did before this feature existed.

See `docs/sync-deep-dive.md` for the full push/pull step-by-step and a household-specific
sequence-diagram scenario (grocery-item LWW), added alongside the existing recipe-sync scenarios.

---

## Amendment: renaming and removing grocery items (November 2026)

The list is derived from the plan's recipes, so a rename or removal cannot live on a list item —
it would vanish on the next recompute. Both are stored as an overlay on the existing
`shopping_list_checks` row, keyed by the original `itemKey`: `displayNameOverride` (display-only;
key, section and quantity still come from the recipes) and `removed` (distinct from `deletedAt`,
which means the item left the list because the plan changed). They travel on the same
`SyncGroceryListItem` and so follow Decision 7's row-level last-writer-wins: a concurrent tick can
overwrite a rename, and vice versa. A removed item stays hidden even if a later recipe edit changes
its quantity.

---

## Amendment: household members see each other's recipes (November 2026)

**Supersedes the last sentence of Decision 1** ("A user's recipe library, search results, and
bookmarks are **not** shared"). Decided 2026-11-16 alongside the Android security review
(`docs/security-review-android.md`, A1).

A1 found that Room still holds the rows of accounts that signed out on the device, and that local
search and the catalog stream read the whole `recipes` table. The fix filters every recipe list by
who may see it, and that forced the question of what a household member may see. The answer is the
member's own recipes, every PUBLIC recipe, and **every recipe, PRIVATE included, authored by a
member of their household**. A household is a family or flatshare (a handful of people), so this
doesn't turn into a large pool.

- **Android (done):** `RecipeDao`'s `VISIBLE_TO_USER` predicate is
  `creatorId = :userId OR privacy = 'PUBLIC' OR creatorId IN (SELECT userId FROM household_members)`.
  It is used by the catalog stream (`DefaultRecipeRepository.getRecipesPreviewStream` /
  `getRecipesStream`) and the offline search fallback. `household_members` caches only the
  current account's household and is cleared on logout and account switch, so a former household
  can't leak in. Reads by id (`observeRecipesWithDetailsByIds`) stay unfiltered, because their
  ids come from surfaces already scoped to the user, and a shared plan must keep showing a recipe
  whose author has left.
- **Backend (done, jmuci/Chef.ai_Backend#132, closes #130):** one shared rule,
  `creator_id = me OR privacy = 'PUBLIC' OR creator_id IN (active co-members)`, applied to
  `/sync/pull` (co-member recipes and their tombstones ride the normal paged delta) and to
  server-side search. For consistency it also widens `GET /api/v1/recipes/{id}`, the bookmark-push
  gate, the library bookmark list, meal-plan reference validation and meal-plan recipe cards, so a
  search hit never 404s on detail or fails to bookmark.
  - **Joining:** for each pair of members, sharing starts at the later of their two `joined_at`
    times. A co-member's older non-PUBLIC recipe is reported as changed at that moment, so devices
    with a pre-join cursor pick it up on the next pull, in both directions, without a cursor reset.
  - **Leaving:** the clause drops both ways and no tombstone is sent. The Android predicate hides
    the rows, since the departed author is no longer in the cached `household_members`.
  - **Push:** unchanged. A recipe whose `creatorId` isn't the JWT subject is still rejected with
    `CREATOR_MISMATCH`, so a member can't overwrite another member's recipe.
  - Verified on an emulator against a local backend (2026-11-17): account B, in A's household,
    finds A's PRIVATE recipe in search both online and offline after a sync.
- **Bookmarks** stay per user. The Recipes tab lists the user's own bookmarks, so household
  recipes show up in search, plan generation and plan views, not in someone else's collection.

---

## Status

Complete. PRs A1–A12 (`docs/archive/prompts/households-android-prompt.md` §9) and the follow-up fixes
#226–#228 are merged.

---

## Consequences

**Good**

- Zero risk to existing personal recipes, meal plans, or accounts — every existing row's behavior is
  provably unchanged (`householdId` defaults to null; every other column is untouched).
- The read-through cache design means household membership can never itself cause a Room FK
  violation on refresh, regardless of ordering between household and meal-plan sync.
- The schema for the eventual shared-grocery-list sync lands in one migration instead of two.

**Bad / deferred**

- **No deferred deep linking.** An invite link opened when the app isn't installed has no Play
  Store hand-off yet; the manual invite-code entry screen is the acknowledged v1 fallback.
- **Silent last-writer-wins on the grocery list** (see Decision 7): two people ticking the same
  item in the same aisle will occasionally see a tick disappear with no explanation. `SyncState
  .CONFLICT` exists in the enum but is unused here, same as everywhere else in this codebase.
- ~~**No "who checked this" attribution** in the UI~~ — done: the shopping list shows who ticked
  an item (`ShoppingListRow`), from `checkedBy`. Not yet exercised with two live accounts.
- **`assetlinks.json` hosting is outside this repository.** It is served
  (checked 2026-11-16), but it lists a single SHA-256 fingerprint: one developer machine's debug
  keystore. Builds signed with any other key fail verification. The shared emulator's install
  reports `pocket-chef.app: 1024` (failed) under a different signature. On Android 12+ an
  unverified link opens in the browser; on 9–11 another app declaring the same filter can appear in
  the chooser and receive the invite token (security review A12). **Before a release:** add the
  release or Play App Signing fingerprint (and any CI debug key) to the file, then check
  `adb shell pm get-app-links com.tenmilelabs.chefai` reports `verified`.

---

## Amendment: plans made in a household are shared; members see each other's plans (December 2026)

QA found two gaps that stopped sharing working at all. (1) Nothing set `meal_plans.householdId`, and
the backend accepts it only on insert, so every plan stayed personal.
`DefaultMealPlanRepository.createMealPlan` now stamps the cached household on a plan that has none —
covering the wizard and "repeat a saved plan". This makes sharing **automatic per plan made while in
a household**, not the opt-in per plan Decision 1 describes; plans made before joining stay personal
and there is still no UI to share them. (2) The plan list queries filtered `userId = :userId`, hiding
plans pulled from other members. `MealPlanDao.observeMealPlansForUser` / `observeDaysForUser` now also
match `householdId` of the cached household, and the repository re-queries when that cache changes.

---

## Amendment: meal-plan slots merge per slot, not per plan (December 2026)

**Supersedes** Decision 7's "two members edit the same day's recipe assignment" paragraph.

**Problem (QA 2026-12-05, F3).** Every push sends the whole plan, and the server either rejected it
(`existing.updatedAt > incoming.updatedAt`) or replaced every day row with the pushed copy. Two
members editing *different* slots of the same plan at about the same time therefore lost one edit
with no notice: Bob removes Saturday lunch, Alice removes Saturday dinner, and whichever whole-plan
copy wins brings the other slot back. With three or more members editing one plan this is a common
case, not a corner case.

**Decision.** Each day carries a last-edit time per slot, and the server merges slot by slot.

- `SyncMealPlanDayDto` gains two optional fields, `lunchUpdatedAt` and `dinnerUpdatedAt` (epoch
  millis, client clock, like every other `updatedAt`). Both directions: push and pull.
- A client stamps a slot whenever it changes the recipe in it (assign, swap, remove, undo, move,
  generate). Slots it did not touch keep the stamp it last pulled. Clients always send both stamps.
- The server, for each pushed day whose id it already stores, keeps the stored slot when its stamp
  is newer than the pushed one, and takes the pushed slot otherwise. A missing stamp (an older
  client, or a row written before this change) counts as the plan's `updatedAt` on that side, which
  is exactly the old whole-plan rule, so old and new clients interoperate.
- Plan-level fields (name, status, preferences, start date, deletion) and the *set* of days (days
  added, removed or regenerated with new ids) still follow the plan's `updatedAt`. A push that loses
  at plan level still has its newer slots merged into the days the server keeps; it is reported as
  accepted when at least one slot was taken, and as a conflict (as before) when nothing was.
- The stored plan `updatedAt` becomes the newer of the two, and `server_updated_at` is bumped, so
  every member's next pull receives the merged plan.
- A client applying a pull onto a local plan that is still `PENDING` does the same per-slot merge,
  so an edit made while a sync was in flight is not lost before it is pushed.
- The server ignores a push that edits a plan it already holds as deleted (a stale client must not
  resurrect or edit a tombstone). Deletion itself still follows the plan's `updatedAt`.

**Still last-writer-wins:** two members changing the *same* slot (newest stamp wins, no notice), and
structure changes (regenerating the plan, adding or removing days) racing with slot edits.
Cooked marks stay local-only and are unaffected.

**Schema.** Room: `meal_plan_days.lunchUpdatedAt` / `dinnerUpdatedAt`, `INTEGER NOT NULL`, backfilled
from the parent plan's `updatedAt`. Postgres: `meal_plan_days.lunch_updated_at` /
`dinner_updated_at`, `BIGINT NULL` (added by `createMissingTablesAndColumns`; null means "the plan's
`updatedAt`").
