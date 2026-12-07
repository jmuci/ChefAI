# Exploratory QA — 2026-12-06 (round 5, after the Low-severity fixes)

About 25 minutes of device time (20:08–20:33 MST) on three Android emulators and the web client. This round
verifies the fixes merged since [round 4](exploratory-qa-2026-12-06.md): F6 (#376), F8/F10/F13/F14/F15 (#377) and the
web batch N2/N3/F11/F12/F16 (chefai-web #51). It reports findings only: no code was changed.

## Setup

| Item | Value |
|---|---|
| Android build | debug from `main` @ `6397da3a` (#377), API → `http://10.0.2.2:8081` (temporary edit to `app/build.gradle.kts`, reverted after the build) |
| Devices | `emulator-5554` (QA_Alice), `emulator-5556` (QA_Bob), `emulator-5558` (QA_Carol). API 36 |
| Backend | Ktor on `localhost:8081` from backend `main` @ `264b986` (#145), Postgres `postgres_db/chefai_db` |
| Web | `chefai-web` `main` @ `a6e4f7b` (#51), `next dev -p 3100`, `CHEFAI_API_URL=http://localhost:8081`, built-in browser |
| Accounts | `alice2` (5554), `bob2` (5556, owner of `WebTest_Family`), `qaf6r4` (5558, joined then removed in this round), `wendy2` (web) |
| Production | Nothing in this round called production |
| Evidence | screenshots `r5_*.png` in `/private/tmp/claude-501/s/226067279883/scratchpad/` |

## Fix verification

| ID | Case | Result |
|---|---|---|
| F6 | Periodic sync after login | **Pass** (state check only): Carol's `recipe_periodic_sync` was enqueued by a login on the fix build and has `initial_delay = 24 h`. Alice and Bob still show `initial_delay = 0` because their work was enqueued before the fix and `KEEP` leaves it; it changes on their next logout/login. The two-pull race itself was verified on the PR branch (same code) and not re-run |
| F8 | Bob (owner) on the Household screen for 95 s, Ktor client log | **Pass**: the screen now polls only `households/{id}/invites`, every 30 s. `households/me`, `invites/pending` and `sync/pull` come from the 30 s household sync. About 8 requests a minute in total, down from about 14 |
| F10 | New recipe, type a title, Home, `kill -9` the process, relaunch | **Pass**: the editor reopens with the typed title (`r5_f10c.png`). The draft row is written about 2.3 s after Home (`onStop` plus the async write), so a kill inside that window still loses it. A first attempt killed after 1 s and lost the title |
| F13 | Alice (member) opens an invite link for her own household | **Pass**: "You're already in WebTest_Family … nothing to join" plus "Open household" (`r5_f13.png`). The invite stayed unaccepted in Postgres |
| F14 | Carol joins, ticks Broccoli (synced: `checked_by = qaf6r4`), Bob removes Carol, Alice opens the list | **Pass** on Android: "Checked by a former member" (`r5_f14_alice.png`). See N4 for the web |
| F15 | Search `_` and `%` | **Pass**: "No recipes found / Try a different search term." `pa_` online returns 20 results because the backend's `to_tsquery` treats it as the prefix `pa`; that's expected. The local fallback now escapes `LIKE` wildcards |
| N2 | `/meal-plans` and `/plans/<slug>/shopping-nope` | **Pass**: "There's nothing at this address." Recipe URLs still say "That recipe doesn't exist or isn't public." This also covers the first F17 bullet |
| N3 | Week view, Thu 10 with only dinner filled | **Pass**: shows the `DINNER` label |
| F11 | Double-click Remove on Sat dinner (360 px) | **Pass**: "Remove Saturday dinner? Yes, remove / Cancel" stays up; nothing removed |
| F12 | Plan detail at 360 px and 768 px, incl. "Roast fennel and aubergine paella" | **Pass**: title and duration wrap above the Swap/Remove buttons, no overlap |
| F16 | Shopping list checkboxes | **Pass**: all 28 have names, e.g. "Broccoli, 540 g" |

Regression spot-check: Carol had the shopping list open when Bob removed her, and it closed to "Meal plan not
found" (F2 still holds; see the observation below on its wording).

## New findings

### N4 (Low) — Web: a tick by a member who has since left shows no attribution
- Status: CONFIRMED
- Steps: as in F14. Then open the plan's shopping list on the web as `wendy2`.
- Actual: Broccoli is ticked and struck through with no "✓ by …", while the other ticks show "✓ by bob2" and
  "✓ by wendy2".
- Expected: the same fallback as Android, "✓ by a former member".
- Cause: `src/lib/shopping-list/for-plan.ts:18-20` resolves `checkedBy` only against the current household roster, and
  `ShoppingList.tsx:180` renders nothing when the name is missing. This is the web half of F14.

### N5 (Low/Medium) — Android: a new-recipe draft is unreachable once the editor's saved state is gone
- Status: CONFIRMED (via force-stop and via the editor's Close button; swipe-away from Recents not run, but it clears
  saved state the same way)
- Steps: 1. Recipes → Create recipe, type a title. 2. Force-stop the app (or close the editor with ✕). 3. Create recipe
  again.
- Actual: the editor opens empty. The old draft row is still in `recipe_drafts` (`isNewRecipe = 1`), but nothing in the
  app can open it, so it is orphaned. Alice's device now holds two such rows.
- Expected: offer to resume the last unsaved new-recipe draft, or discard it when the editor is closed.
- Cause: a create-mode draft is keyed by a fresh `recipeId` kept only in `SavedStateHandle`
  (`RecipeEditorViewModel.kt:66-80`). `RecipeDraftDao` has no query that lists drafts. F10 covers process death, which
  restores saved state. It does not cover the user closing the app or the editor.

## Observations (not filed)
- A member who is removed while viewing a shared plan sees "Meal plan not found. This meal plan may have been
  deleted." They were removed, so "You no longer have access to this plan" would be more accurate.
- The F8 change leaves `households/me` and `invites/pending` on the 30 s household sync. That's fine, but a member's
  Household screen now makes no requests of its own, so roster changes show up only through that sync.
