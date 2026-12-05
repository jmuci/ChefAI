# Household QA — 2026-12-05

**Build:** debug `1.0.0-a5b43edf` (branch `claude/household-qa-testing-cfd507`, main @ `a5b43edf`)
**Backend:** local Docker (`chefai_service` + `postgres_db`), emulators → `http://10.0.2.2:8080`
**Devices:** 3 × Pixel 6 API 36 emulators (`QA_Alice` 5554, `QA_Bob` 5556, `QA_Carol` 5558)
**Accounts:** `alice_qa` (owner), `bob_qa`, `carol_qa` — registered through the UI.
**Method:** UI driven over adb. State cross-checked in the app's Room DB (`run-as … sqlite3`) and the
backend Postgres. One backend row was edited by hand (see B1) to get past a blocker.

## Verdict

**Not shippable as a "shared plan + grocery list" feature.** Household *membership* works end to
end (create, email invite, link invite, accept, remove-from-list, leave). The thing households exist
for — members seeing and editing a shared plan and list — has no working path in the UI.

## Scenario results

| # | Scenario | Result |
|---|----------|--------|
| 1 | Register 3 accounts | Pass |
| 2 | Alice creates household | Pass |
| 3 | Invite Bob by email → Bob sees pending invite → Accept | Pass (but see U1, U2) |
| 4 | Invite Carol by link → open `https://pocket-chef.app/invite?token=…` → Join | Pass |
| 5 | Same link, host `chefai.app` (what the local backend emits) | **Fail** — see F3 |
| 6 | Owner creates a plan; members see it | **Fail** — B1, B2 |
| 7 | Grocery tick propagates to members | Pass at data layer only (rows reach Bob/Carol's Room); not visible in UI because of B2 |
| 8 | Member can tick items on a shared list | **Blocked** by B2 |
| 9 | Carol leaves | Pass — server drops membership, Carol's local household rows/shared plan/checks removed, Alice and Bob see 2 members after re-entering the screen |
| 10 | Reuse Carol's single-use link after she left | Pass — rejected ("expired, revoked, or exhausted") |
| 11 | Members list refresh on other devices | **Fail** — F2 |

## Failures

> **B1 and B2 are fixed on this branch** (`DefaultMealPlanRepository.createMealPlan` stamps the cached
> household; `MealPlanDao.observe*ForUser` take a `householdId`). Re-verified on a device: Bob saw
> Alice's shared plan and list, ticked an item (`checked_by` = Bob on the server), and a plan Bob
> created reached the backend with `household_id` set.

### B1 (Blocker) — **FIXED** — a plan created by a household member is never attached to the household
`meal_plans.householdId` is never written by Android outside the leave/cleanup DAO queries
(`grep householdId` in `app/src/main`: no assignment on plan creation, generation, or edit). The
backend only accepts `household_id` on **insert** (`SyncService.kt`, "unchanged on update") and
validates it against the caller's active household. Observed: Alice created a 3-day plan while in
QA_Family → local `householdId = NULL` → backend `household_id` NULL → nothing shared.
Even after a local edit that set `householdId` + `PENDING`, the push was accepted, the server kept
NULL, and the next pull overwrote the local value.
Fix direction: set `householdId = session.household?.householdId` when a plan is created (wizard,
generator, saved-plan instantiate). Decide what happens to plans that existed before the user joined
(ADR-014 says opt-in per plan, but there is no opt-in UI either).
**Workaround used to continue:** `UPDATE meal_plans SET household_id=… , server_updated_at=now()` in
Postgres. After that Bob and Carol's devices pulled the plan, its days and (later) grocery checks.

### B2 (Blocker) — **FIXED** — shared plans owned by someone else are stored but never displayed
`MealPlanDao.observeMealPlansForUser` and `observeDaysForUser` filter `userId = :userId`
(`MealPlanDao.kt:15`, `:76-88`). Bob's Room held Alice's plan (`3-day meal plan`, `householdId` set,
3 days) yet Bob's Week view and Plans tab did not show it, and its shopping list was unreachable.
The view-models already branch on `plan.householdId != null` (`ownerDisplayName`, `SharedByBadge`),
so the UI was built for this; the data layer query was not widened. Needs
`WHERE userId = :userId OR householdId = :householdId`.
Consequence: members cannot see, edit or tick anything on a shared plan or list. Scenarios 6–8
cannot pass until B1 and B2 are both fixed.

### F1 (High) — **FIXED (backend PR + Android fallback)** — member names and avatars are blank everywhere
`GET /api/v1/households/me` returns `displayName: ""` and `avatarUrl: ""` for every member (checked
with curl). UI consequences:
- Members list shows a "?" avatar with an empty name; rows are only distinguishable by "you" /
  "Member" / "Owner".
- Invite landing screen reads `INVITED BY ` with nothing after it.
- Remove confirm text would read " will lose access…" (`%1$s` empty).
- Shared-plan badge falls back to "owner couldn't be resolved".
Looks like the backend household query joins a profile field that registration never fills (the
username entered at sign-up is not used). Fix in backend; Android should also fall back to something
(e.g. "Member 2") rather than an empty string.

### F2 (Medium) — **FIXED (15 s refresh while visible)** — household screen is stale until re-entered
After Bob accepted, Alice's open Household screen kept showing "1 member" and the Bob pending
invite until she left and re-opened the screen. Same on Bob/Alice after Carol left. ADR-014 accepts
stale cache, but there is no pull-to-refresh, no refresh on resume, and no polling. Owner can click
"Remove" on a member that already left.

### F3 (Medium, config) — **FIXED (backend default now pocket-chef.app)** — invite link host mismatch
Local backend default `inviteBaseUrl` = `https://chefai.app/invite`; the app manifest and
`InviteLinkParser` only accept `pocket-chef.app`. `am start` with the `chefai.app` link →
"unable to resolve Intent". ADR-014 Decision 6 says it was amended to `pocket-chef.app`, but the
backend `application.yaml` default and its comment still say `chefai.app`. Confirm prod/staging set
`INVITE_BASE_URL`; fix the default.

### F4 (Low) — **FIXED** — role subtitle wrong for the owner
For other members the secondary line always says "Member", even on the Owner's row (which also
carries the Owner badge). Seen on Bob's and Carol's screens.

### F5 (Low) — **NOT REPRODUCIBLE** — no error feedback when the server is unreachable during sign-up
With the backend down (Docker had been quit to free RAM), tapping Create Account left the form
unchanged for 6 s with no spinner and no error. Needs a retest with a deliberate outage and a longer
wait; may just be a slow timeout with no loading state.

### F6 (Low) — **NOT REPRODUCIBLE** — early grocery ticks lost
Two ticks made on Alice right before the emulators were killed (host out of memory) were not in
`shopping_list_checks` after reboot. Likely an artifact of the kill (`-no-snapshot`), but ticks do
reach `SYNCED` within ~15 s when the app is left alone, so worth one retest with `force-stop`
immediately after a tick.

### Retest (2026-12-05, after the fixes)
- **F5:** with airplane mode on, Create Account shows the snackbar "No internet connection. Please
  check your network settings." within 1 s of the tap (logcat: `ENETUNREACH`). The original "nothing
  happened" was a tap that never reached the button while the keyboard was dismissing; not an app bug.
- **F6:** ticking an item and force-stopping the app in the same adb call, and ticking while offline
  then force-stopping, both left the row in Room as `PENDING`; it synced on relaunch / reconnect.
  The original loss came from killing the emulator process, which doesn't flush the DB.

## Improvements

- **U1 (FIXED)** Pending-invite card on the Household screen shows only "Expires In 7 days" — no household
  name, no inviter. Accepting blind is a trust problem; include both (needs F1 fixed for the inviter).
- **U2** ~~"Expires In 7 days" has a stray capital "In".~~ Fixed: shows the same absolute date as the owner row.
- **U3** The household screen should say what is shared and what isn't ("Your recipes stay yours")
  before the user creates or joins; today only the invite landing says it.
- **U4** After joining, offer to share an existing plan (opt-in) — currently there is no way.
- **U5** Link invite: no confirmation that a link was created/copied; the share sheet opens
  immediately with the raw token visible.
- **U6** Owner row has no "Leave" explanation: not tested what happens when the owner leaves with
  members remaining (ADR/Delete-account copy implies ownership passes to the longest member).
- **U7** Consider showing the member count/role on the Meal Plans screen so users know a plan is
  shared; `SharedByBadge` exists but is never reachable for non-owners (B2).

## Test-environment notes (not product bugs)
- `QA_Bob`/`QA_Carol` were cloned from an AVD that already contained an anonymous "5-day meal plan".
  On sign-in each pushed that same UUID; the server rejected it (owned by another user), the row
  went `CANCELLED`, but the plan **still shows in the UI** (known gap in CLAUDE.md: parked rows are
  not surfaced). Worth a thought: a cross-account UUID collision should probably not be possible.
- Host RAM was exhausted (swap 88 % full). Emulators died on two Docker restarts; the three-emulator
  setup needs ~6 GB free beyond Docker.

## Not covered
- Owner leaving / ownership transfer; removing a member as owner (button present, not exercised).
- Private (non-catalog) recipe visibility through the household gap clause.
- Two members ticking the same item offline (LWW, ADR-014 Decision 7).
- Bob ticking an item (blocked by B2); per-member edits to day assignments.
- Decline invite, revoke invite, rename household, signed-out invite link, "already in a household".
