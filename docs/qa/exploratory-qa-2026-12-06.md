# Exploratory QA — 2026-12-06 (round 4, after the F1/F2/F3/F7/F18 fixes)

About 20 minutes of device time (18:12–18:30 MST) on two Android emulators and the web client. This round checks
the fixes from the [2026-12-05 report](exploratory-qa-2026-12-05.md) after they merged and deployed, re-tests the
open findings, and then probes the new per-slot merge (ADR-014, December 2026 amendment). It reports findings
only: no code was changed.

## Setup

| Item | Value |
|---|---|
| Android build | debug from `main` @ `fde60353` (#374), API → `http://10.0.2.2:8081` (temporary edit to `app/build.gradle.kts`, reverted after the build) |
| Devices | `emulator-5554` (QA_Alice), `emulator-5556` (QA_Bob). Pixel 6 class, API 36. Room schema 20 on both |
| Backend | Ktor on `localhost:8081` from backend `main` @ `7492dcc` (#147), Postgres `postgres_db/chefai_db` |
| Web | `chefai-web` `main` @ `6c9876e` (#50), `next dev -p 3100`, `CHEFAI_API_URL=http://localhost:8081`, built-in browser |
| Accounts | `alice2` (5554), `bob2` (5556, household owner), `wendy2` (web), all in `WebTest_Family` |
| Production | Backend "Deploy to VPS" and Vercel succeeded for the merged commits. Nothing in this round called production |
| Evidence | screenshots in `/private/tmp/claude-501/s/226067279883/scratchpad/r4/` |

Not covered: the 19→20 Room upgrade from a pre-F3 install. Both devices were already on 20 from the F3
verification build. The migration tests (`migrate19To20_…`, `migrateAll1To20_…`) cover it.

## Regression results

| # | Case | Platform | Result |
|---|---|---|---|
| 1 | F3: Alice offline removes Tue lunch, Bob online removes Tue dinner of the shared plan, Alice reconnects | A+B | **Pass**: both slots empty on both phones and the web, both plans `SYNCED` |
| 2 | F3 (web): stale plan page removes Wed **dinner** after Bob removed Wed **lunch** on Android | web+B | **Pass**: web succeeds; both removals on both phones within 30 s |
| 3 | F3 (web): stale plan page removes the **same** slot Bob just removed | web+B | **Pass**: "This plan changed on another device." + Reload |
| 4 | New server rule: Alice edits a shared plan offline, Bob deletes it, Alice reconnects | A+B | **Pass**: push rejected, plan stays deleted on the server, Alice's copy deleted and `SYNCED` |
| 5 | Clock skew: Alice's clock +2 h, removes a slot and syncs | A | **Pass**: the server clamps the stamp to its own `now` and the pull returns the clamped value, so a fast device can't keep re-winning old slots |
| 6 | F1, F2, F7, F18 | — | Not re-run: verified on the emulators against the same code earlier on 2026-12-06 before the PRs merged |

## Open findings from 2026-12-05, re-checked

| ID | Status today |
|---|---|
| F4 "Synced" while offline | **Still reproduces**: airplane mode + a pending removal, header shows the synced cloud (`r4/a_f4b.png`) |
| F5 Meal Plans header lost | **Still reproduces**, and the trigger is **any configuration change**, not just rotation: switching to dark mode with font scale 1.3 also removes it (`r4/b_dark.png`). It comes back after switching Week ↔ Plans |
| F6 two pulls on login | Not re-run (needs a re-login with credentials). The login paths that request sync are unchanged (`SessionManager.kt:187,203,209`) |
| F8, F10–F17 | Not re-run; no code touched them |
| F9 offline import says "not a valid link" | **Still reproduces** (`r4/a_f9.png`) |

## New findings

### N1 (Low) — The "Removed … / Undo" snackbar never times out
- Status: CONFIRMED
- Steps: 1. Week view, remove a meal. 2. Wait several minutes, change week, remove another meal elsewhere.
- Expected: the snackbar goes away after a few seconds, like a normal undo.
- Actual: it stays until dismissed, across week navigation (`r4/a_next.png`: "Removed Red onion pickle" still on
  screen about 2 minutes later on another week). Tapping Undo then restores an old removal the user may have
  forgotten about.
- Cause: `MealPlansScreen.kt:123` calls `showSnackbar(actionLabel = …)` without a `duration`. Material 3 defaults to
  `SnackbarDuration.Indefinite` when there is an action. The same pattern is in `MealPlanDetailScreen.kt:119` and
  `ShoppingListScreen.kt:89`. Pass `SnackbarDuration.Long`.

### N2 (Low) — Web 404 for an unknown page talks about a recipe
- Status: CONFIRMED
- Steps: open `http://localhost:3100/meal-plans` (the real route is `/plans`).
- Actual: "Page not found — That recipe doesn't exist or isn't public."
- Expected: a generic not-found message. Only recipe URLs should mention recipes.

### N3 (Low) — Web week view hides the slot label when only one slot of a day is filled
- Status: CONFIRMED
- Steps: in a lunch + dinner plan, remove one slot of a day (Thu 10 lunch here).
- Actual: the web shows "Tofu Veggie Bowl · 27 min" with no "Dinner" label, while the next day shows "Lunch" and
  "Dinner". Android shows the empty slot as "Add recipe · Lunch", so the two clients disagree on what's planned.
- Cause: `WeekView.tsx:199` labels meals only when `both` slots are filled. That is right for a dinners-only plan,
  but ambiguous once a lunch + dinner plan loses a slot.

### Environment note (not an app bug)
`QA_Alice` (up about 20 h) stopped returning screenshots: `screencap` returned 0 bytes and a soft `reboot` never
finished booting. A cold restart of the emulator fixed it. If a QA agent gets empty screenshots, restart its emulator
before reporting a UI bug.

## Observations (not filed)
- The Android new-plan wizard defaults the start date to the day after the household's last plan ends (Sat Dec 12
  while today is Sun Dec 6). That's plausible, but nothing on screen says why it isn't today.
- The recipe picker only offers saved recipes. With no saved recipes, "Add recipe" leads to an empty sheet, and the
  test accounts have none. It's correct, but on a fresh account it's a dead end that could link to Search.
