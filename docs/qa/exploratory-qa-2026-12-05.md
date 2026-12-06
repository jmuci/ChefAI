# Exploratory + critical-path QA — 2026-12-05 (round 3)

About 53 minutes of active device time (22:04–22:57 MST) on two Android emulators and the web client. The pass
covered the critical cases from `docs/qa/` and then tried to break the app with fast, concurrent,
offline and lifecycle-heavy use. It reports findings only: no code was changed.

## Setup

| Item | Value |
|---|---|
| Android build | debug `1.0.0-6411e7a6-debug` (branch `claude/household-qa-round2`, PR #372), API → `http://10.0.2.2:8081` |
| Devices | `emulator-5554` (AVD QA_Alice), `emulator-5556` (AVD QA_Bob). Pixel 6 class, API 36 |
| Backend | Ktor on `localhost:8081` (`Chef.ai_Backend-qa-fixes`), Postgres `postgres_db/chefai_db`, shared with the Docker backend on :8080 |
| Web | `chefai-web` `origin/main` @ `a4909e4`, `next dev -p 3100`, `CHEFAI_API_URL=http://localhost:8081`, built-in browser |
| Accounts | `alice2` (emulator-5554), `bob2` (emulator-5556, household owner), `wendy2` (web), all in `WebTest_Family`; throwaway `qa3-r1@example.com` registered through the Android UI |
| Evidence | screenshots and logs in `/private/tmp/claude-501/s/226067279883/scratchpad/` (referred to below as `$S/`); memory samples in `$S/x/mem.log` |

Method: adb input with `qa.sh`, the UI read with `uiautomator`, state checked in Room (`run-as … sqlite3`) and
in Postgres, and app traffic read from logcat (`HttpClient: REQUEST:`). Each finding was reproduced unless marked
SUSPECTED.

## Critical-case results

| # | Case | Platform | Result |
|---|---|---|---|
| 1 | Two members tick different items at the same moment (Android ×2) | A+B | Pass: converged in under 5 s |
| 2 | Three-way ticks (web Salmon, Bob untick Onion, Alice Shrimp) plus 7 rapid toggles on Milk | A+B+web | Pass: all three stores identical after 40 s |
| 3 | Same item ticked offline on both devices, reconnect one after the other (sync-deep-dive 5.7) | A+B | Pass: last writer (Bob's untick) won everywhere |
| 4 | Sync indicator while offline | A+B | **Fail**: header keeps showing "Synced" (see F4) |
| 5 | Web plan created with "Share with household" → appears on Android | web→A+B | Pass (about 25 s, from the 30 s household sync) |
| 6 | Android "Add to meal plan" (in landscape) → web | B→web | Pass: shown on next web load |
| 7 | Web removes a slot → Android shopping list updates live | web→A | Pass: quantities rescaled, list 11→10 items |
| 8 | Two members remove different slots of the same day at the same moment | A+B | **Fail**: one removal silently reverted (F3) |
| 9 | Plan deleted on web while a member has it open on Android | web→B | **Fail**: screen stays open and editable (F2) |
| 10 | Tick on Android vs web for a synonym-folded item ("All purpose flour") | A↔web | **Fail**: ticks never cross (F1) |
| 11 | Web "Uncheck all" while Android list open | web→A | Pass (also clears Android-only keys) |
| 12 | Leave household (double tap on confirm) → re-invite by email (mixed case + spaces) → accept (double tap) | A+B | Pass: one request each; plans and ticks come back after rejoin |
| 13 | Owner removes a member who has the shared list open | B→qa3 | Household screen correct; open list stays usable (F2); tick then rejected and parked `CANCELLED` |
| 14 | Join by invite link (Android, new account) and the same link for an existing member (Android and web) | A, web | Pass: rejected without spending the single-use token; wording minor (F13) |
| 15 | Logout → guest cannot see the household member's private recipe or shared plans | A | Pass |
| 16 | Account switch alice2 → bob2 → alice2 on one device | A | Pass: no cross-account data; alice2's own plan restored. Duplicate full pull seen (F6) |
| 17 | Offline logout with a pending change → warning dialog | B | Pass ("1 change hasn't been uploaded yet…") |
| 18 | Wrong password → correct password, double tap on Log In | A | Pass: one request, inline error |
| 19 | Register with 40-char username, double tap on Create Account | A | Pass: one request |
| 20 | Web: double-click Create plan / Create recipe | web | Pass: one row each |
| 21 | Emoji/RTL/ZWJ/flag/Zalgo/RLO recipe created on web → Android search and detail | web→B | Pass: renders correctly, private recipe visible to members only |
| 22 | Recipe editor process death (`am kill` in background) | B | Draft restored only if 10 s autosave had run (F10) |
| 23 | 41 rapid taps on one shopping item (4 s) | A | Pass: final state correct and synced in 2 s, no jank/ANR |
| 24 | Rotation ×20 across detail, add-to-plan sheet, meal plans | A+B | No crash; Meal Plans header lost (F5) |
| 25 | Rapid tab switching ×60 + back ×10 | B | Pass |
| 26 | URL import: SSRF `169.254.169.254` | A | Pass (refused) |
| 27 | URL import while offline | A | **Fail**: says "doesn't look like a valid link" (F9) |
| 28 | Idle 4 min with app foregrounded | A+B | Works; network noise noted (F7, F8) |
| 29 | Backgrounded app | B | Pass: no polling while in background |
| 30 | Web deletes a recipe that is in the shared plan while Bob has the recipe open | web→B | Pass: "Recipe Not Found" on detail, plan slot shows "Recipe not available" on Android and web |
| 31 | Offline plan edit → `am kill` → reopen offline → reconnect | B | Pass: row stays PENDING and syncs. Plan detail restored **without its header** (F5) |
| 32 | Android wizard: 7 days, lunch + dinner, Vegan, 12 servings, double tap Create | B | Pass: one plan, household-stamped, vegan. See F17 for meal quality |
| 33 | Web removes Saturday dinner while Android removes Saturday lunch | web+B | **Fail**: web removal reverted (F3) |
| 34 | Rename and remove a list item on Android → other member and web | B→A, web | Android peer: pass. **Web: fail** (F18) |
| 35 | Exit/relaunch ×3, rotation ×18 total, forced GC | A+B | No leak (see memory) |

## Findings

Severity: Critical / High / Medium / Low. Counts: **Critical 0 · High 2 · Medium 7 · Low 9** (18 findings).

### F1 (High) — Android and web disagree on shopping-list item keys, so ticks for synonym items never sync between them
- Status: CONFIRMED (Android ↔ web, shared plan `01a249ba`)
- Steps: 1. Shared plan containing a recipe with "All purpose flour". 2. On Android tick "All purpose flour".
  3. Open the same list on the web. 4. Tick it on the web.
- Expected: one shared tick; both clients show it checked.
- Actual: the web shows it unchecked after step 3. Postgres then holds two rows for the same item:
  ```
   item_key          | checked | updated_at
   all purpose flour | t       | 1796535565476   <- web
   plain flour       | t       | 1796535514709   <- Android
  ```
  Each client only reads its own key, so a household where one person shops from the web and another from the
  phone gets lists that disagree.
- Cause: Android keys with `ShoppingItemNames` (synonym folding, e.g. `"plain flour" to listOf("all-purpose
  flour", "all purpose flour")`, plus `rocket/arugula`, `prawn/shrimp`, `beetroot/beet`, `spring onion/scallion`,
  `minced beef`, olive-oil variants, and dropped prep notes). The web's `nameKey` (`src/lib/shopping-list/builder.ts:102`)
  only trims, lowercases and collapses whitespace, although its comment says it "must equal Android's … byte for
  byte". This is the same root cause as W3's display differences, but here it corrupts shared state, not only the
  display.

### F2 (High) — Plan detail and shopping list stay open and editable after the plan is deleted by another member or the user is removed
- Status: CONFIRMED (three times)
- Steps: 1. Bob opens a shared plan's shopping list (`B385862A`, created by wendy2). 2. wendy2 deletes the plan on
  the web. 3. Wait for the 30 s sync (Room row gets `deletedAt`).
- Expected: the screen closes or shows "This plan was deleted" (the shopping list already does this when the row
  is hard-deleted, as seen when Alice *left* the household: "Meal plan not found").
- Actual: the list still shows "1 of 21 picked up" and accepts ticks. Back goes to the plan detail, which
  still shows "Shared by wendy2", Remove buttons, Print and Delete — **12 minutes later it was still open**
  (`$S/deleted_plan_detail_still_open_12min.png`). Removing a recipe from it creates a PENDING update that the
  server applies to the tombstoned plan (`meal_plans.updated_at` bumped from 1796534083192 to 1796534149404 while
  `deleted_at` stays set). Same behaviour for a member removed by the owner (`$S/removed_member_list_still_open.png`):
  the list stays interactive and the next tick is rejected with `MEAL_PLAN_NOT_ACCESSIBLE` and silently parked as
  `CANCELLED`.
- Cause: `MealPlanDao.observeMealPlanById` / `getMealPlanById` (`MealPlanDao.kt:29-33`) select by uuid without
  `deletedAt IS NULL`, so screens observing a plan by id never see it disappear. The backend also accepts edits to a
  deleted plan.

### F3 (Medium) — Concurrent edits to different slots of a shared plan: one is silently reverted
- Status: CONFIRMED
- Steps: 1. Both devices open the shared plan detail; Saturday has Paella for lunch and dinner. 2. At the same
  moment Bob removes lunch and Alice removes dinner. 3. Wait for sync.
- Expected: both slots empty (two different fields changed).
- Actual: both devices showed "Removed Paella / Undo", but after sync lunch is back on both devices and the web.
  Alice's whole-plan write (`updatedAt 1796534883935`) overwrote Bob's. Reproduced across clients too: the web
  removed Saturday dinner of plan `01a249e8` while Bob removed Saturday lunch, and Bob's push (which still carried
  the dinner) brought Lentil Soup back on the server and the web.
- Note: ADR-014 accepts plan-level last-writer-wins, but with three members editing one plan, edits that
  vanish with no notice are a real risk. At minimum, LWW should work per day/slot.

### F4 (Medium) — Sync indicator says "Synced" while the device is offline with pending changes
- Status: CONFIRMED (both devices)
- Steps: 1. `svc wifi disable; svc data disable`. 2. Tick an item (row PENDING). 3. Look at the cloud icon.
- Expected: Offline (or pending) state.
- Actual: "Synced" for as long as the device was offline (`$S/off_synced_alice.png`). Logcat: `NetworkMonitor$networkCallback:
  Network lost, isOnline=true` while `dumpsys connectivity` reports `Active default network: none`.
- Cause: `NetworkMonitor.onLost` (`core/data/sync/NetworkMonitor.kt:37-41`) re-reads
  `connectivityManager.activeNetwork` inside the callback, which still returns the network being lost, so `isOnline`
  stays `true`. `SyncStatusViewModel` therefore never shows Offline. (The offline logout dialog still works because
  it depends on a failed push.)

### F5 (Medium) — Meal Plans header (title, Week/Plans toggle, sync, profile) disappears after a rotation
- Status: CONFIRMED (2 of 2, portrait→landscape→portrait)
- Steps: 1. Open the Meal Plans tab. 2. Rotate to landscape (and back).
- Expected: the header stays.
- Actual: no top bar in landscape *or* after returning to portrait.
  The same happens to the **plan detail** after process death (no Back, title, Print or Delete:
  `$S/plan_detail_after_process_death_no_header.png`) and to the **shopping list** after rotation (no Back:
  `$S/shopping_list_after_rotation_no_header.png`). System back still works. The Week/Plans switch and profile menu can't be
  reached until you switch tabs and come back. Scrolling doesn't bring it back. Home is unaffected.
  Evidence: `$S/week_land_alice.png`, `$S/mealplans_portrait_after_rotation.png`.
- Suspected cause: `ChefAINavGraph.kt:674` builds the Meal Plans bar inside `navController.currentBackStackEntry?.let { … }`,
  a non-observable read. After Activity recreation it is null on first composition, and nothing recomposes it,
  because `currentRoute` is restored by `rememberSaveable` and the listener only writes when the route changes. The
  plan-detail branch (`:690`) uses the same pattern.

### F6 (Medium) — Login starts two full pulls at once
- Status: CONFIRMED (logcat 22:24:16)
- Steps: log out, then log in as another user.
- Actual: two `SyncWorker`s start in the same millisecond, both `Pull: starting from checkpoint=0`, each downloads
  53 + 790 + 3 rows and upserts 846 rows. On a real account that doubles the first-sync cost, and two writers race
  on the same rows and checkpoint.
- Expected: one unique work chain (REPLACE/KEEP) for the post-login sync.

### F7 (Medium) — Every 30 s household sync re-downloads all recipes referenced by shared plans
- Status: CONFIRMED (Android logs + backend `gapRecipes=2..3` on every pull)
- Steps: sit on any screen as a household member.
- Actual: every pull returns "received 3 recipes" (later 2) with ingredients, allergens, tags and labels, even when
  the checkpoint has not moved. Room upserts them every 30 s, which re-emits every Flow that watches recipes.
  `SyncRepository.findDeltaRecipes` KDoc: the household gap clause is "unconditional on `server_updated_at`".
  This was harmless while sync ran on foreground only. At 30 s it costs ~120 full recipe aggregates an hour per
  shared plan recipe, per device. Cost grows with plans × recipes × members.
- Fix direction: gate the gap clause on the plan/day `server_updated_at` or the membership-join time, or let the
  client send the ids it already holds.

### F8 (Low) — Household screen polls 3 endpoints every 15 s on top of the 30 s sync
- Status: CONFIRMED
- While the Household screen is open: `households/me`, `invites/pending`, `households/{id}/invites` every 15 s plus
  `sync/pull` every 30 s, so **14 requests/min**. Debug logging adds about 360 logcat lines/min from the app
  (`System.out` HTTP logger, about 244/min). Polling correctly stops in the background (0 requests in 65 s).
  Idle with the app open on a non-household screen (22:42:40–22:46:30, both devices): exactly 2 `sync/pull` per
  minute, about 150 app log lines/min. About 40 % of those are `System.out` HTTP logs, the rest WorkManager
  scheduling (`WM-GreedyScheduler/Processor/WorkerWrapper`), because each 30 s tick enqueues and runs a one-off
  worker. No errors, no growth.
- Low-impact while the screen is open, but worth a back-off or an ETag.

### F9 (Medium) — URL import offline says "That doesn't look like a valid link"
- Status: CONFIRMED
- Steps: airplane mode → Import recipe → `https://example.com/recipe` → Import.
- Expected: "No connection" / network error (the same URL online gives "Couldn't reach that site — check your
  connection").
- Actual: invalid-link error (`$S/import_offline.png`), which tells the user the link is wrong.
- Cause: `SystemHostResolver.resolve` turns `UnknownHostException` into an empty list, and `normalizeAndValidateUrl`
  maps "no addresses" to `RecipeImportResult.InvalidUrl`.

### F10 (Low) — Recipe editor loses up to 10 s of typing on process death
- Status: CONFIRMED
- Steps: New recipe → type a title → Home within 10 s → `am kill` → reopen.
- Actual: blank form; `recipe_drafts` empty. If ≥10 s pass first, the draft is restored ("Kill Two").
- Cause: `RecipeEditorViewModel.startAutoSave` saves only on a 10 s timer; nothing saves on `ON_STOP`.

### F11 (Low) — Web: a double click on a slot's Remove bypasses the confirmation
- Status: CONFIRMED
- Steps: web plan detail → double-click "Remove" on Sunday dinner.
- Actual: the second click lands on "Remove Sunday dinner? → Remove", which renders where the trigger was, and the
  slot is deleted at once ("Removing…").

### F12 (Low) — Web plan detail: recipe title and duration overlap the Swap/Remove buttons
- Status: CONFIRMED at 800 px and 375 px viewports (dark theme): "Paella / 1 h" and "Jamaican Fried Dumplings /
  1 h 7 min" run under the Swap button. Screenshot in the session's browser tool results.

### F13 (Low) — "Already in a household" wording when the link is for *your* household
- Android (`$S/invite_already_member.png`) and web both say "Leave your current household before joining a new
  one" to alice2/wendy2 who are already in `WebTest_Family`. The token is correctly not consumed.
- The web landing also offers "Join WebTest_Family" to an existing member; the error only comes after the click.

### F14 (Low) — Tick from a member who has since left shows no attribution
- After qa3 ticked Oil and was removed, Android shows Oil ticked with no "Checked by …" line and the web shows no
  "✓ by". Fall back to "a former member" or similar (related to A2).

### F15 (Low) — Search: symbol-only query shows a blank screen
- `_` or `%` in Search → no results, no "No recipes found", no browse categories (`$S/search_underscore.png`).
  `%25%25` correctly shows "No recipes found".

### F16 (Low) — Web checkboxes have no accessible name
- Every shopping-list checkbox is exposed as `checkbox "on"` (no item name). Screen-reader users can't tell items apart.

### F17 (Low) — Misc UX seen on the way
- Web 404 under `/plans/<slug>/shopping` reads "That recipe doesn't exist or isn't public."
- Web new-recipe quantity `1e307` is rejected with "A number above 0".
- Android Plans list: two plans both titled "3-day meal plan", no "Shared by" on the cards, and a Delete icon on
  another member's plan (wendy2's plan on Bob's device). Not tried whether a member may delete another member's plan.
- A ticked shopping item stays ticked when its quantity later grows (Shrimp 100 g → 200 g after a slot was
  added). Arguably intended; worth a design decision.
- Re-selecting the current bottom tab does not pop to the tab root (Meal Plans reopened a plan detail twice and my
  header tap hit Print).
- Android "Add to meal plan" onto an occupied slot (Mon dinner) replaces the recipe with no confirmation
  (priority-backlog item "overwriting a slot via Add to meal plan").
- The removed-recipe "Undo" snackbar on plan detail had a Dismiss button and was still showing more than 2 minutes later,
  covering the "Shopping list" button.
- The plan detail hides "Shopping list · N items" when the plan has no recipes, even with a hand-added item on its
  list, so that list can only be reached from the week card.
- Recipe detail for a deleted recipe says "Recipe Not Found! Oops! This was not supposed to happen", which reads as
  a crash. "This recipe was deleted" would fit better.
- Android wizard: "Save at least **10** recipes…". Web wizard: "Save at least **20** recipes…".
- Android's wizard has no "Share with household" choice (plans are always shared when in a household). The web has an
  opt-in checkbox that defaults to off. The two clients disagree on the default.
- Generator picked "Red onion pickle" (lunch) and "Padron peppers" (dinner, 3000 g on the list) as meals for a
  vegan 7-day plan.
- Push log "accepted=0, conflicts=0, errors=0" ignores meal-plan/grocery results (`SyncOrchestrator.kt:279-281` only
  count `response.accepted/errors`), e.g. a `MEAL_PLAN_NOT_ACCESSIBLE` push logs `errors=0`.

### F18 (Medium) — Web ignores shopping-list renames and removals made on Android
- Status: CONFIRMED
- Steps: 1. Android (Bob): long-press "Paprika" → rename to "Smoked Paprika QA…"; long-press "Salt" → Remove.
  2. Both rows sync (`display_name_override` set, `removed = t` in Postgres; Alice's device applies both).
  3. Open the list on the web.
- Expected: web shows "Smoked Paprika QA…" and hides Salt.
- Actual: web still shows "Paprika" and "Salt", and counts "0 of 50" against Android's "48". Together with F1, the
  web and Android lists for one shared plan differ in item names, item count and tick state.

### Environment note (not a product bug)
`server_updated_at` is `timestamp without time zone`. The :8081 JVM runs in MST and the Docker backend in UTC, so
rows written by the two backends to the shared DB carry wall-clock values 7 h apart (`22:13` vs `16:25` for rows a
few hours apart). In this session that is a mixed-backend artifact. In production a JVM time zone change or DST
would move the pull cursor; worth storing UTC explicitly.

## Memory over time

`dumpsys meminfo com.tenmilelabs.chefai` (KB). Full log: `$S/x/mem.log`.

| Time | Alice PSS | Alice Java/Native | Alice Views/Act | Bob PSS | Bob Java/Native | Bob Views/Act |
|---|---|---|---|---|---|---|
| 22:04 | 171 228 | 19 224 / 31 632 | 14 / 1 | 183 454 | 19 232 / 44 324 | 16 / 1 |
| 22:10 | 171 011 | 22 976 / 28 340 | 14 / 1 | 171 806 | 21 376 / 30 180 | 12 / 1 |
| 22:16 | 175 134 | 26 324 / 28 852 | 14 / 1 | 148 574 | 22 452 / 39 608 | 14 / 1 |
| 22:22 | 168 883 | 23 180 / 24 900 | 14 / 1 | 184 116* | 20 096 / 47 408 | 14 / 1 |
| 22:26 | 183 324 | 33 876 / 26 928 | 14 / 1 | 162 145 | 22 588 / 39 180 | 14 / 1 |
| 22:30 | 174 428 | 25 212 / 26 792 | 14 / 1 | 182 998 | 25 088 / 52 252 | 30 / 1 (dialog open) |
| 22:34 | 183 893 | 28 600 / 32 340 | 17 / 1 | 183 675 | 26 992 / 51 168 | 26 / 1 |
| 22:36 | 187 346 | 29 480 / 33 564 | 52 / **5** (right after 4 rotations) | 184 375 | 26 892 / 51 408 | 16 / 1 |
| 22:37 | 179 337 after 12 more rotations + 3 forced GCs | 21 912 / – | 23 / **2** | – | – | – |
| 22:41 | 190 357 | 28 640 / 37 516 | 30 / 2 | 184 239 | 25 700 / 51 972 | 16 / 1 |
| 22:46 (after 4 min idle) | 182 856 | 21 792 / 36 944 | 27 / 2 | 139 985 | 21 252 / 36 268 | 16 / 1 |
| 22:53 (Bob after 12 rotations of a 48-item list) | 157 407 | 21 340 / 41 836 | 37 / 3 | 189 114† | 26 592 / 45 836 | 41 / 4 |
| 22:54 after forced GC | 155 272 | 15 460 / – | 37 / 3 | 167 794 | 17 932 / – | 14 / **1** |
| 22:55 Alice after 3 exit/relaunch cycles + GC | 191 858 | – | 36 / **3** | – | – | – |
| 22:56 final (after GC) | 162 210 | 15 660 / 52 436 | 36 / 3 | 171 657 | 24 080 / 30 156 | 16 / 1 |

† Bob's process restarted again at 22:48 (process-death test, pid 6235 → 8707).

\* Bob's process was restarted at 22:18 by the process-death test (pid 3524 → 6235).

**Verdict: no leak found.** PSS moves within 135–192 MB on both devices with no steady climb. The Java heap goes
back to ~15–22 MB after GC. On Bob, Activities return to 1 after GC even after 12 rotations. On Alice, 1–2 destroyed
Activities stay retained after GC: 2 after the first rotation batch (no change after 12 more rotations), then 3 after a
back-exit/relaunch (no change after 3 more exit/relaunch cycles). So the count is bounded and does not grow per
event. Probably framework/IME, but a heap dump would confirm the holder. Native heap moves between 25 and 61 MB
(image/graphics caches) and falls back after GC, with no trend. LeakCanary isn't in the build, so a heap dump would be needed to prove
the retained Activity's owner.

## Crashes / ANRs

**0 crashes, 0 ANRs, 0 app StrictMode violations** on both devices during the session (`logcat -b crash`
empty for the app; no `FATAL`, `ANR in`, `E AndroidRuntime`, `OutOfMemory`). The `StrictMode` lines in logcat
come from GMS (`pid 1604/1967`), not the app. Backend log: 0 `ERROR`/`Exception`. The only `WARN` is the expected
wrong-password login.

## Not covered
- Token expiry / refresh races (no way to expire a JWT from outside in this time).
- Photo upload (pick, offline, killed mid-upload).
- Timers, notifications, doze.
- Saved plans, cook history sync, go-to/starred.
- Share-intent import, and import of a real recipe page (deliberately no third-party fetches beyond `example.com`).
- Emoji/RTL typed on Android (adb `input text` can't send non-ASCII; covered via web-authored content instead).
- Large font, dark mode on Android, TalkBack, split-screen.
- A member deleting another member's plan (Delete is offered on Android and web; not exercised, to keep the shared
  plan for other tests).
- Owner leaving with members remaining (covered in round 2).

## Cleanup / state left behind
- Both emulators and the :8081 backend left running; accelerometer rotation on both emulators left off, portrait.
- Test data added on the local DB: wendy2's "QA-RTL Shakshuka" recipe (created, later deleted); wendy2's deleted
  test plan `b385862a`; bob2's 7-day vegan plan `01a249e8` (shared; Saturday lunch removed, Paprika renamed, Salt
  removed); account `qa3-r1@example.com` (removed from the household, one hand-added list item on alice2's device);
  shared plan `01a249ba` is now empty; alice2 left and rejoined `WebTest_Family`.
- Web :3100 server stopped and its worktree removed.
