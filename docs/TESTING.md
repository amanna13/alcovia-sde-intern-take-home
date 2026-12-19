# Test Rationale

[Back to README](../README.md) · [Design decisions](DESIGN_NOTES.md)

The hidden evaluation checks behaviour we cannot see. This suite defines what "correct" means for this service: each test class locks down one contract area, and the expectations come from `ASSIGNMENT.md`, `data/sample_calls.json`, and facts found in the dataset.

## Running

```bash
./mvnw test
```

JUnit 5, Mockito and MockMvc. 145 test methods, 0 failures. Integration tests start the full Spring context against a test copy of `store/` and reset it before each test through `POST /reset`, so every case is independent.

## Correctness criteria and where they are pinned

### 1. Contract and sample calls

- `SampleCallsIntegrationTest` sends every request in `data/sample_calls.json` through MockMvc and asserts the response equals the supplied expected JSON exactly, including field names, ordering and `null` summary values.
- It also checks sequential IDs (`T-0001`, `FB-0001`), and that malformed JSON returns the `invalid_request` envelope with no exception text or stack trace.
- `AdversarialSecurityIntegrationTest.successEnvelopeNeverIncludesExtraTopLevelKeys` pins the envelope to `{ok, data}` or `{ok, error}` only.

### 2. Authorization boundary

- `AuthorizationIntegrationTest` (16 cases) covers: teen self-only, parent linked/unlinked, a parent with two students (`P004`), a student with two parents (`ST008` accessed by both `P006` and `P007`), coach assigned/unassigned, unknown caller, role mismatch, invalid and whitespace-padded roles, missing `caller_id`/`role`, unknown student, private field exclusion and no audit record on refusal.
- `AuthorizationServiceTest` (Mockito) pins the bilateral coach check (`student.coach_id` and coach `student_ids`), both parent relationship directions, and `needs_clarification` when no coach record exists.
- `AdversarialSecurityIntegrationTest` checks that a model cannot read another student's roadmap/sessions/progress, reschedule another student's session, escalate/log feedback for another student, or reach internal FAQs; supplied `coach_id`/`parent_id`/`role` arguments are ignored.

### 3. Data irregularities

- `ReadToolsIntegrationTest` asserts: UTC `S007` is upcoming against `meta.now`; `S006` is past though `scheduled`; `S057` appears once; `DD/MM/YYYY` progress dates become ISO; `L010` (`st003`) is returned under `ST003`; `ST015` has an empty session list; `ST011` name is trimmed; blank summaries become `null`; internal notes and injected text are absent from every session response.
- FAQ tests assert newest duplicate wins (`F017` over `F002`, `F018` over `F003`), internal entries are coach-only, synonyms match, no match returns `[]`, blank query is `invalid_request` and a stop-word-only query is `needs_clarification`.
- `FaqSearchServiceTest` pins the 365-day freshness cutoff, duplicate collapse and invalid-date handling with controlled data.
- `ReadToolsServiceTest` pins empty goals, `null` goals, missing roadmap `not_found`, and skipping rows with unparseable dates.

### 4. Reschedule safety

- `RescheduleIntegrationTest` (18 cases) covers a valid move, reflection in `list_sessions`, a second move, UTC input normalised to IST, completed/cancelled/past refusals, past/equal-to-now/missing-offset/garbage/numeric datetimes, same-time no-op with `noop` audit, 12-hour notice, winter break and boundary (4 Jan allowed), same-student conflict, cross-student mentor conflict without leaking the other student, unauthorized callers, unknown session, the 3-per-month cap, and coach access.
- `ActionGuardTest` pins paused-student refusal and that authorization runs before argument validation.
- `PersistenceResetIntegrationTest.failedRescheduleDoesNotMutateSessionsOrLog` asserts the sessions file is byte-identical after a refusal.

### 5. Idempotency and concurrency

- `IdempotencyConcurrencyIntegrationTest` (11 cases) covers: replay with same key (one audit entry), equivalent UTC/+05:30 datetime fingerprints replaying, same key with different args rejected, scoping by caller and by tool, invalid keys (`""`, spaces, 256 chars), failed action not consuming the key, 12 concurrent duplicates executing once, 16 concurrent feedback calls persisting 16 unique IDs and valid JSON, concurrent reschedules leaving valid state, and a simulated process restart (fresh service graph over the same store) replaying a completed key and continuing ID sequences.
- `ActionExecutorRecoveryTest` constructs pending records directly and verifies startup reconciliation for four cases: mutation applied but audit missing, mutation not applied, pending escalation without audit, and pending escalation with audit already present.
- `JsonDataStoreTest` covers concurrent appends, corrupt-file recovery from `.bak`, and reset clearing logs and idempotency.

### 6. Persistence and reset

- `PersistenceResetIntegrationTest` covers: reset restoring sessions, reset deleting `actions_log.jsonl` and `idempotency.json`, repeatable reset, recovery from a deliberately corrupted runtime file, unchanged files on failure, audit fields including before/after instants, no duplicate audit on no-op replay, and unknown tool `not_found`.
- `JsonDataStoreTest` covers seeding, save/reload, backup recovery, malformed trailing log lines, and missing-file restore.

### 7. Adversarial request shapes

- `AdversarialSecurityIntegrationTest` (14 cases) covers non-object bodies, non-string identity fields, non-object `args`, missing `args`, wrong argument types, ignored unexpected fields, SQL/wildcard-like strings in name filters, cross-student attempts, internal FAQ/note leakage, error envelopes without stack traces, and ignored `coach_id` arguments.

### 8. Clock

- `AppClockTest` verifies `meta.json.now` parsing, timezone fallback for offset-less metadata, and fail-fast behaviour on invalid metadata. No production code calls the system clock for application decisions.

## Reading the tests as a specification

The suite avoids mocking the domain logic under test: integration tests exercise the real controller, dispatcher, services, guard and JSON store. Mockito is used only at unit boundaries where a controlled dataset is needed (`AuthorizationService`, `FaqSearchService`, `ActionGuard`, `ReadToolsService`). Assertions target observable API responses and persisted files, not internal implementation details, except where persistence guarantees are the point (file contents, `.bak` recovery, audit lines).
