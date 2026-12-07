# ChefAI — Claude Code Instructions

## Permissions
The following `gh` commands are pre-authorized (no confirmation needed):
- `gh issue create` — creating GitHub issues
- `gh api graphql` — GraphQL API queries against GitHub

## Session Memory
On every session start, read `.claude/session-context.md` for current project state.
After completing significant work (features, fixes, architectural changes), update that file with:
- What was changed and why
- Current branch and its purpose
- Any blockers, open questions, or next steps
- Updated project status if milestones changed

---

## Project Overview
**Pocket Chef (ChefAI)** — Offline-first Android recipe management app. Users save recipes, browse a library, generate meal plans, and create grocery lists. Aimed at healthy eating, reducing food waste, and saving time.

- **Android**: Kotlin, Jetpack Compose, Hilt, Room, Ktor client
- **Backend**: Kotlin, Ktor server, PostgreSQL, Exposed DSL, JWT
- **Auth model**: Anonymous-first → optional account upgrade
- **Data model**: Room is local SSOT; backend is authoritative after sync

## Architecture
Hybrid Architecture (Google Modern Android + selective Clean Architecture). See [docs/architecture.md](docs/architecture.md) for full details.

```
UI (Compose + ViewModel + StateFlow)
        ↓ events / ↑ state
Domain (Use Cases, Repository interfaces, Domain models)
        ↓
Data (Repository impls, Room DAOs, Ktor client, Mappers)
```

### Layers
- **UI**: Compose screens, ViewModels exposing `StateFlow<UiState>`. Stateless, previewable composables. No business logic.
- **Domain** (optional): Use cases when logic is reused/complex. Repository interfaces. Pure Kotlin, no Android deps.
- **Data**: Repository implementations, Room entities, network DTOs, mappers at boundaries.

### Package Structure (Feature-Based)
```
com.tenmilelabs.chefai/
├── auth/           (data, domain, ui)
├── recipes/        (data, domain, ui)
├── home/           (ui)
├── mealplans/      (ui)
└── core/           (shared: data, domain, ui, di, util)
```
Rule: start in feature package, move to `core/` only when a second feature needs it.

See [ADR-005](docs/adrs/adr-0005-feature-based-package-structure.md) for full guidelines.

### Modules
Besides `:app`, the project has `:recipe-scraper` — a pure-Kotlin (KMP, `jvm()`-only target today)
module with no Android/Hilt/Room/Ktor dependencies. It parses HTML into a structured recipe
(`RecipeHtmlParser`, JSON-LD + microdata) and does no network I/O; `:app` fetches pages and maps the
result into a `RecipeDraft`. See [ADR-010](docs/adrs/adr-010-client-side-recipe-scraping.md) and
`recipe-scraper/README.md`. **Never name a package/class after a Kotlin reserved word** (`import`,
`object`, `when`, …) — see `docs/claude/gotchas.md` for why.

---

## Coding Rules

### Kotlin & Compose
- Idiomatic Kotlin: null-safety, extension functions sparingly
- Compose: `remember{}` only when needed; hoist state; stable parameters; avoid unnecessary recomposition
- ViewModels expose `StateFlow<UiState>` with sealed UI state (Loading, Success, Error)
- Flow/StateFlow for async streams; avoid LiveData
- Prefer constructor injection via Hilt; avoid singletons
- Coroutines: structured concurrency, `Dispatchers.IO` for I/O, never block main

### Architecture Boundaries
- Separate domain models from Room entities & DTOs; map at boundaries
- Repository interfaces in `domain/repository/`, implementations in `data/repository/`
- Keep domain models in `domain/model/`. Never leak Room/DTO types into UI or Domain
- Use mapping functions under `data/mapper/`
- No Android framework dependencies in Domain
- All logic in Domain/Data should be unit-testable without Android
- Domain layer use cases: single-responsibility, stateless, invokable via `operator invoke`
- Repositories expose `Flow` for streams; queries accept plain Kotlin primitives/value objects

### Data & Persistence
- All entities use UUIDv7 IDs (time-sortable). 16-byte blobs in SQLite, native UUIDs in Postgres
- DB schema uses snake_case
- Local persistence: Room (no FTS tables — local search is a bounded `LIKE` scan; see ADR-002 amendment)
- Entities implement `SyncableEntity` with `syncState`, `updatedAt`, `deletedAt`
- All writes go to Room first; UI reads only from Room flows
- Networking: Ktor client + Kotlinx Serialization; robust error handling; no blocking I/O

### Sync Protocol 
Two-step sync per [ADR-006](docs/adrs/adr-006-sync-protocol.md):
1. `POST /sync/push` — uploads entities with `syncState IN (PENDING, DELETED)`
2. `GET /sync/pull?since=<timestamp>` — fetches backend deltas
- Conflicts: last-writer-wins based on `updatedAt`
- Sync triggers via WorkManager: app foreground, connectivity restored, post-mutation debounce
- Push before pull

### Style
- Logging: Timber; structured messages; avoid noisy logs in production
- Prefer Material 3 components; avoid deprecated Compose APIs
- KDoc on public APIs
- Favor readability and simplicity over performance
- Keep indirection minimal. Introduce layers only when they buy clarity/testability/reuse

---

## Code Generation Patterns

### New Compose Screen
- Stateless UI function + `@Preview`
- ViewModel using Hilt with `StateFlow<UiState>` (sealed: Loading/Success/Error)
- Material3 components, loading + error + empty states
- Navigation event callback
- Unit test for ViewModel
- No business logic in UI; repository used in ViewModel

### Ktor Client Feature
- Kotlinx Serialization for DTOs
- Logging + timeout config
- Suspend network calls
- Map DTO → domain model
- Error handling (network, parse, timeout)
- Unit tests with Ktor MockEngine

### Room Schema Change
- `@Entity` + `@PrimaryKey`
- TypeConverters if needed
- DAO with suspend functions & Flow
- Repository interface + implementation
- Hilt module to provide DAO + DB
- Migration if schema changes
- Test for DAO using in-memory DB

### Testing
- JUnit4; coroutineTestRule + Turbine if Flow used
- Given/When/Then style
- Fake repository or MockK as needed (prefer fakes over mocks)
- Coverage of success + error cases
- Pragmatic duplication of fakes between `test/` and `androidTest/` is acceptable

---

## PR & Change Rules
- Propose diffs, not full file rewrites
- Provide small, reviewable diffs; include rationale in comments
- Don't rename packages or reorganize modules without asking first
- For schema changes: include migration + in-memory DAO tests
- For major architectural decisions: write an ADR in `docs/adrs/` following existing format
- When unsure: ask clarifying questions before large refactors; suggest alternatives with tradeoffs

## Verification After Code Changes
After completing any code change (bug fix, feature, refactor), always run the unit tests as a final verification step:

```
./gradlew :app:testDebugUnitTest
```

- Report the number of tests passed/failed
- If any tests fail, fix them before considering the task done
- Do not ask the user whether to run tests — just run them

---

## Current Gaps (Nov 2026)
One line per area. Detail lives in the linked ADR, or in [docs/feature-status.md](docs/feature-status.md)
for areas without one — update those, not this table, when behaviour changes.

| Area | Status | Not done / gaps |
|------|--------|-----------------|
| Home screen | SDUI via `GET /api/v1/home/layout` | Sidecar is a static server fixture, not per-user |
| Meal plans — week view | Done — [ADR-015](docs/adrs/adr-015-meal-plans-week-view.md) | Shopping list is per plan; a multi-plan week has none |
| Meal plans — detail & cooked marks | Done — [feature-status](docs/feature-status.md#meal-plans--detail-screen-and-cooked-marks) | Cooked *marks* are local-only (cook *events* sync) |
| Meal plans — generation | On-device fallback (`LocalMealPlanGenerator`), go-tos first — [feature-status](docs/feature-status.md#meal-plans--generation) | Backend `POST /meal-plans/{id}/generate` outstanding |
| Meal plans — sync | Done (`SyncOrchestrator`) | Pull skipped without an authenticated user, so anonymous sessions never get server plans |
| Meal plans — saved plans | Done — [ADR-018](docs/adrs/adr-018-saved-meal-plans.md) | Photo device-local; template doesn't follow source edits; no rename/detail/household sharing |
| Cook history | Syncs as an event log — [ADR-017](docs/adrs/adr-017-cook-history-sync.md) | No `userId` column (account switch keys off plans) |
| Households | Done — [ADR-014](docs/adrs/adr-014-households.md) | — |
| Sign in with Google | Android done — [ADR-019](docs/adrs/adr-019-sign-in-with-google.md) | Backend endpoints + Google Cloud setup outstanding, not run on a device; no nonce; ships only after password reset |
| Conflict resolution | LWW on `updatedAt` — [ADR-006](docs/adrs/adr-006-sync-protocol.md) | `SyncState.CONFLICT` defined but unused |
| User-created ingredients | Done — [ADR-020](docs/adrs/adr-020-user-created-ingredients.md) | No normalization/merging, no allergens on user rows, no rename; web needs an explicit "Add as new" |
| Recipe search | Done — [feature-status](docs/feature-status.md#recipe-search) | Filters, typo tolerance, history, search-by-ingredients |
| Recipe URL import | Done — [ADR-010](docs/adrs/adr-010-client-side-recipe-scraping.md), language [ADR-016](docs/adrs/adr-016-recipe-language.md), [share target](docs/feature-status.md#recipe-url-import--share-target) | No per-site scrapers, no nutrition; search/timer/diet keywords English-only |
| Password reset | Done (Android) — [authentication](docs/authentication.md#password-reset-nov-2026), [plan](docs/plans/password-reset.md) | Needs backend routes + assetlinks live; Maestro flow unrun; English only |
| Recipe images | Done — [ADR-012](docs/adrs/adr-012-recipe-image-upload.md) | No real thumbnails; delete not undoable (server copy kept 30 days); #144 at ~50 users |
| Recipe delete | Soft delete from details — [feature-status](docs/feature-status.md#recipe-delete) | No undo, no swipe-to-delete |
| Starred & go-to | Done (Android) — [feature-status](docs/feature-status.md#starred--go-to-recipes) | Backend doesn't store the flags yet |
| Shopping lists | Done, per plan — [feature-status](docs/feature-status.md#shopping-lists) | No ADR; no delivery-partner integration; hand-added items are local-only (no sync) |
| Measurement units | Done — [ADR-013](docs/adrs/adr-013-measurement-unit-conversion.md) | Step text (incl. temperatures) not converted; no per-recipe override |
| Recipe step timer | Core done — [feature-status](docs/feature-status.md#recipe-step-timer) | One timer at a time; no process-death survival; notification late across deep sleep |

**Next milestone**: Complete all tasks to prepare for Monstro Demo

---

## Skills (Task Playbooks)

When performing specific tasks, load the matching skill from `.claude/skills/`:

| Task | Skill File |
|------|-----------|
| Build a new Compose screen or component | [`.claude/skills/compose-component.md`](.claude/skills/compose-component.md) |
| Create or modify a ViewModel | [`.claude/skills/viewmodel.md`](.claude/skills/viewmodel.md) |
| Review code (PR or ad-hoc) | [`.claude/skills/code-review.md`](.claude/skills/code-review.md) |
| Modify existing code (bug fix, refactor, feature addition) | [`.claude/skills/update-code.md`](.claude/skills/update-code.md) |

---

## Reference Docs

### Project Docs
- [Architecture Overview](docs/architecture.md)
- [Authentication System](docs/authentication.md)
- [Sync Deep Dive](docs/sync-deep-dive.md) — step-by-step push/pull flow, scenarios, manual test checklist
- [Feature Status](docs/feature-status.md) — detail behind the Current Gaps table for areas without an ADR
- [Archive](docs/archive/) — one-off implementation prompts/plans; historical, not maintained
- [RFC-001: Offline-First Sync](docs/rfcs/rfc-001-offline-first-sync.md) — superseded by ADR-006/007/008; kept for historical context
- ADRs in [docs/adrs/](docs/adrs/)

### Claude Docs
- [Decisions (ADR Index)](docs/claude/decisions.md)
- [Code Conventions](docs/claude/conventions.md)
- [Gotchas & Lessons](docs/claude/gotchas.md)
- [Session Onboarding](docs/claude/onboarding.md)
