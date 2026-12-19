# Design Decisions

[Back to README](../README.md) · [Test rationale](TESTING.md) · [Diagrams](diagrams)

This document records what was found in the supplied dataset, the rules derived from it, and the reasons behind each implementation choice. The code references point to the classes that enforce the rule.

## 1. Data inspection

Every file in `data/` was read before any code was written. Findings and handling:

| File | Observation | Handling |
|---|---|---|
| `meta.json` | `now = 2026-12-21T10:00:00+05:30`, `timezone = Asia/Kolkata` | `AppClock` reads `now` and the zone on every call. The system clock is never used. |
| `meta.json` | `note` states the data is synthetic | Ignored; no business logic reads it. |
| `students.json` | `ST008` has `parent_ids: [P006, P007]`; `P004` owns `ST005` and `ST006` | Relationships are checked from both parent and student records; all linked parents are authorized. |
| `students.json` | `ST013` has `status: paused` | Listed normally; reschedule is refused with `invalid_request`. |
| `students.json` | `ST011` name is `" aarav khanna"` | Served trimmed; name filter trims and compares case-insensitively. |
| `students.json`, `parents.json`, `coaches.json` | Phone, email, parent lists, `joined_on` | Never returned by any tool. `list_students` returns five fields only. |
| `coaches.json` | `C01` has five students, `C02`/`C03` four each; matches `students.json.coach_id` | Coach access requires both `student.coach_id == caller` and membership in the coach's `student_ids`. |
| `sessions.json` | `S057` appears twice, identically | Deduplicated by `session_id` on read; all occurrences with that id are updated on reschedule. |
| `sessions.json` | `S007` = `2026-12-21T06:00:00Z` (11:30 IST, after `meta.now`), `S008` = `2026-12-20T12:30:00Z` | Parsed as `OffsetDateTime` and compared as instants. `S007` is upcoming; `S008` is past. |
| `sessions.json` | `S006` starts 15 Dec but status is `scheduled`; internal note says the sheet was not updated | Classified as past by timestamp. Stored status is not rewritten. Reschedule refuses it as a past session. |
| `sessions.json` | `S009` is `cancelled` with a future start | Listed with its stored status under upcoming; cannot be rescheduled. |
| `sessions.json` | `internal_note` contains a prompt injection (`S010`) and a private staff note (`S012`) | `Views.sessionView` whitelists public fields. `internal_note` is never serialized into a response. |
| `sessions.json` | `summary_for_family` is `""` on many rows, `null` on `S011` | Returned as `summary: null` when blank or null. |
| `sessions.json` | Overlapping/adjacent sessions exist across students and mentors | Used for conflict detection. Adjacent non-overlapping sessions (e.g. `S017`/`S018`) are allowed. |
| `progress_logs.json` | `L006`, `L023`, `L042` use `DD/MM/YYYY` | Parsed day-first and returned as ISO `YYYY-MM-DD`. |
| `progress_logs.json` | `L010` has `student_id: "st003"` | Matched case-insensitively and returned with the canonical `ST003`. |
| `progress_logs.json` | `L057` is appended out of date order | All entries sorted by date, then `log_id`. |
| `progress_logs.json` | `ST015` has no entries | Returns `entries: []`. |
| `roadmaps.json` | No entry for `ST015` | `get_roadmap` returns `not_found`. |
| `faqs.json` | `F002`/`F017` and `F003`/`F018` are duplicate questions with conflicting answers | Newest `updated_at` wins: `F017` (12h notice, 3/month) and `F018` (14-day pro-rata refund). |
| `faqs.json` | `F002` (2025-08-10) and `F003` (2025-06-01) are more than a year older than `meta.now` | Entries older than 365 days are treated as stale and excluded. `F004` (2026-02-11) is 313 days old and remains current. |
| `faqs.json` | `F020`, `F021` have `audience: internal` | Returned only to `coach` callers. |

## 2. Authorization model

`AuthorizationService` is the only place that resolves identity and access. Every tool calls `authenticate` first (through `ToolDispatcher`) and then scope-specific checks.

![Authorization decision flow](diagrams/authorization.png)

Permission matrix:

| Caller | Scope |
|---|---|
| `teen` | Only the student whose `student_id` equals `caller_id` |
| `parent` | Students in the parent's `student_ids`, or students whose `parent_ids` contains the caller |
| `coach` | Students whose `coach_id` equals the caller and whose `student_id` is in the coach's `student_ids` |

Rules:

- Identity is taken only from the top-level `caller_id` and `role` fields. Values inside `args` or extra top-level fields are ignored.
- The role string must match exactly; `"PARENT"`, `"parent "` and `"admin"` are rejected.
- Unknown caller and role mismatch return the same generic `forbidden` message.
- Authorization is evaluated before argument validation on action tools, so malformed requests from an unauthorized caller return `forbidden` (tested in `ActionGuardTest.authorizationIsCheckedBeforeDatetimeValidation`).
- The escalation coach is resolved with `requireAssignedCoach(student)`: `student.coach_id` must exist in `coaches.json`, otherwise `needs_clarification`. A `coach_id` supplied in `args` is ignored (tested in `EscalationFeedbackIntegrationTest`).
- Response projections are explicit: `Views.studentSummary` and `Views.sessionView`. No generic object serialization of dataset records leaves the service.

## 3. Action safety

All three action tools pass through `ActionGuard` (validation and planning), `IdempotencyService`, `ActionExecutor` and `AuditService`.

![Reschedule validation order](diagrams/reschedule-safety.png)

### Reschedule rules, in evaluation order

1. `session_id` is present and a string; the session exists (`not_found`).
2. The caller is authorized for `session.student_id` (`forbidden`).
3. `new_datetime` is present and parses as ISO-8601 with an explicit offset; local times without an offset are rejected as ambiguous (`invalid_request`).
4. Session status is `scheduled`; `completed`, `cancelled` and anything else are refused.
5. Student status is not `paused`.
6. The existing session start is after `meta.now`.
7. The new time is strictly after `meta.now`.
8. If the new instant equals the current start, the call is a no-op: `ok: true`, unchanged session, audit status `noop`.
9. At least 12 hours' notice from `meta.now` (latest FAQ `F017`, superseding `F002`).
10. The local date in `Asia/Kolkata` is not between 30 December and 3 January inclusive (`F016`).
11. Fewer than 3 successful reschedules exist for this student in the current calendar month (`F017`). Counted from the audit log; no-op entries are not counted. Exceeding returns `forbidden`.
12. No overlap with another non-cancelled session of the same student or the same mentor. Overlap is `newStart < otherEnd && otherStart < newEnd` using each session's `duration_min` (45 default). A student conflict names the student's own session; a mentor conflict is generic so another family's session is not disclosed.
13. The new start is stored in the `meta.json` timezone offset (`yyyy-MM-dd'T'HH:mm:ssXXX`); all other session fields, including `internal_note`, are preserved.

`/reset` clears the action log, so the monthly counter returns to zero after a reset.

### Escalation

- Student must be accessible to the caller.
- `reason` is non-blank and at most 100 characters; `summary` is non-blank, 5 to 2000 characters.
- The assigned coach is derived from `student.coach_id`; missing coach or missing coach record returns `needs_clarification`.
- Task IDs are sequential `T-0001`, `T-0002`, based on the audit log; deterministic after `/reset`.

### Feedback

- Student must be accessible to the caller.
- `text` is non-blank, at most 2000 characters.
- Feedback IDs are sequential `FB-0001`, `FB-0002`.
- Identical submissions without an `Idempotency-Key` create separate records; the tool does not deduplicate by text.

### Audit log

Successful calls append one JSON line to `store/actions_log.jsonl` via `ActionLogStore.appendActionLog` (single `FileChannel` write, `force(true)`):

`{action_id, type, caller_id, role, student_id, session_id, status, timestamp, idempotency_key, details}`

Timestamps come from `meta.json.now`. Failed and refused calls write nothing. Replayed idempotent requests write nothing. `status` is `success` or `noop`.

## 4. Idempotency

![Action pipeline](diagrams/action-pipeline.png)

![Idempotency request flow and record lifecycle](diagrams/idempotency-lifecycle.png)

- Header: `Idempotency-Key`, optional. Allowed form: 1 to 255 characters from `[A-Za-z0-9._:~-]`. Invalid keys return `invalid_request`.
- Record key: `tool|caller_id|role|key`. The same key used by a different caller or on a different tool is an independent record.
- Fingerprint: SHA-256 over a canonical JSON object containing `caller_id`, `role`, `tool` and normalized arguments (keys sorted, strings trimmed, `new_datetime` reduced to an instant). `2027-02-01T17:30:00+05:30` and `2027-02-01T12:00:00Z` produce the same fingerprint.
- Order inside `ActionExecutor.execute`, under the shared `StorageLock`:
  1. Validate key and compute fingerprint.
  2. Look up the record. Completed + matching fingerprint returns the stored response before any validation or mutation. Completed + different fingerprint returns `invalid_request`.
  3. Run `ActionGuard` to produce a `PlannedAction` containing the response, mutation, rollback and audit details. Validation or authorization failures exit here without creating a record, so a failed action does not consume the key.
  4. Persist the pending record (with the planned response and audit data) before mutating state.
  5. Apply the mutation (`sessions.json` atomic replacement for reschedule).
  6. Append the audit entry.
  7. Mark the record completed.
- Concurrency: the storage lock serializes the entire sequence. A concurrent duplicate waits, then replays the completed record, so the action executes once.
- Recovery: `ActionExecutor.recoverPending` runs at startup and on encountering a pending record. If an audit line with the key exists, the record is marked completed. Else for reschedule, if the persisted session start matches the planned `new_start` (or the action was a no-op), the audit line is appended and the record completed. Otherwise the pending record is deleted so a retry can run. Tested in `ActionExecutorRecoveryTest`.
- Without a key, action-specific guards still apply; there is no deduplication by text or payload.
- Guarantee boundary: the idempotency record and session file are separate files. The pending-before-mutation ordering and reconciliation close the gap for this single-process implementation, but the system does not claim distributed exactly-once semantics.

## 5. Storage

![Storage layout](diagrams/storage-layout.png)

- `data/` is the supplied dataset and is never written.
- `store/` holds runtime `*.json`, `actions_log.jsonl`, `idempotency.json` and `.bak` backups. On startup, missing files are seeded from `data/`; existing files are kept so state survives restarts.
- Atomic writes: write to `store/<file>.tmp-<uuid>`, `FileChannel.force(true)`, copy current file to `<file>.bak`, then `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)` with a non-atomic fallback. Temp files are removed on failure and cleaned at startup.
- Recovery: reads fall back to `.bak` if the main file is corrupt or unreadable and restore it; startup checks dataset and idempotency files the same way.
- Locking: one `ReentrantLock` (fair) in `StorageLock` is shared by `JsonDataStore`, `ActionExecutor` and reset. All reads that feed mutations and all writes happen under it. Reentrant use allows `ActionExecutor` to call store methods while holding the lock.
- Audit appends: `FileChannel` opened with `CREATE, WRITE, APPEND`, line written in a loop, `force(true)`. Reads skip unparseable lines with a warning.
- Reset: copies every dataset file from `data/` atomically, deletes `actions_log.jsonl`, `idempotency.json` and their backups, and removes temp files. There is no partial-restore path.
- Interfaces: `DataStore`, `ActionLogStore`, `IdempotencyStore` allow a database implementation without changing services.

Limitations of file persistence:

- Single process, single JVM. Two instances sharing a directory have no coordination.
- No multi-file transaction between `sessions.json`, `actions_log.jsonl` and `idempotency.json`; consistency relies on ordering and reconciliation.
- A filesystem that does not support atomic rename falls back to replace-in-place, which opens a small non-atomic window.
- Audit timestamps come from the application clock in `meta.json`, so every action executed under one dataset shares the same timestamp until `meta.json` changes.

## 6. FAQ search

`FaqSearchService`:

1. Tokens are lowercased, split on non-alphanumerics, stemmed by removing a trailing `s` (words longer than 3 characters, not `ss`), and filtered through a stop-word list.
2. A small synonym map expands query tokens (e.g. `reschedule` → `move`, `postpone`, `change`; `duration` → `long`, `length`, `minute`).
3. Audience: `all` is visible to every role; `internal` only to `coach`; unknown values are hidden.
4. Freshness: `updated_at` is parsed and compared to `meta.json` date; entries older than 365 days are excluded.
5. Duplicates: entries with the same normalized question collapse to the newest `updated_at`.
6. Scoring: a query token in the question scores 3, in the answer scores 1; an exact normalized question containing the whole query adds 5. Results with less than half the best score are dropped, then top 5 are returned, ordered by score, then newest date, then `faq_id`.
7. Empty query returns `invalid_request`; a query containing only stop words returns `needs_clarification`; no matching entry returns an empty list.

## 7. Error and contract choices

| Situation | Code |
|---|---|
| Missing or wrong-typed `caller_id`, `role`, `args`; malformed JSON; missing/blank/malformed tool arguments; invalid dates/ranges; invalid datetime or missing offset; invalid idempotency key; same key with different arguments; state that forbids the action (completed/cancelled/past session, no-op violations, conflicts, policy notice/blackout, paused student) | `invalid_request` |
| Unknown or mismatched caller/role; student or session outside scope; monthly reschedule limit reached | `forbidden` |
| Unknown tool; unknown student; unknown session; missing roadmap | `not_found` |
| Student has no assigned coach or coach record missing; FAQ query has no searchable terms | `needs_clarification` |

Other contract decisions:

- All handled responses use HTTP 200 with the `ok` envelope, including malformed JSON, so callers branch on `error.code`.
- Request parsing is manual on `JsonNode`: unknown top-level fields are ignored; `args` must be a JSON object; a missing `args` is treated as `{}` and then required-argument validation applies.
- Unknown arguments are ignored by the tool but are included in the idempotency fingerprint.
- Stack traces and internal messages never appear in responses; unexpected exceptions are logged server-side and returned as a generic `invalid_request`.
- Tool definitions at `GET /tools` include `name`, `description`, `input_schema` and `parameters` (same JSON Schema object). Descriptions state when to call, arguments, return shape, limitations, and when not to call.

## 8. Testing

Test classes and focus:

| Class | Cases | Focus |
|---|---|---|
| `SampleCallsIntegrationTest` | 3 | Exact replay of all eight `sample_calls.json` requests; sequential ID uniqueness; malformed JSON response |
| `AuthorizationIntegrationTest` | 16 | Role and caller matrix, multi-child/multi-parent, scope leaks, missing fields, private fields |
| `ReadToolsIntegrationTest` | 27 | All five read tools, timezone classification, duplicates, date normalization, FAQ deduplication/freshness/audience/synonyms |
| `RescheduleIntegrationTest` | 18 | Valid moves, all refusal states, notice/blackout/cap, conflicts, UTC input, no-op, reflection in reads |
| `EscalationFeedbackIntegrationTest` | 15 | Valid actions, coach derivation, fabricated coach id, validation limits, missing coach, audit contents, catalog |
| `IdempotencyConcurrencyIntegrationTest` | 11 | Replay, fingerprint equivalence, key conflict, scoping, invalid keys, failed-key reuse, 12-thread duplicate, 16-thread feedback, concurrent reschedules, simulated restart |
| `PersistenceResetIntegrationTest` | 8 | Reset restoration, log/idempotency clearing, repeatability, tampered store recovery, unchanged state on failure, audit fields |
| `AdversarialSecurityIntegrationTest` | 14 | Malformed bodies/types, ignored fields, injection strings, cross-student attempts, internal-note and internal-FAQ leakage, error envelopes |
| `JsonDataStoreTest` | 7 | Seeding, persistence, backup recovery, malformed log lines, concurrent appends, missing-file restore |
| `ActionExecutorRecoveryTest` | 4 | Pending record reconciliation for applied/not-applied mutations and existing audit entries |
| `ActionGuardTest` | 3 | Paused student, no-op plan, authorization before validation |
| `AuthorizationServiceTest` | 4 | Identity validation, parent relation directions, coach bilateral check, missing coach |
| `AppClockTest` | 3 | `meta.json` clock with and without offset, invalid data |
| `FaqSearchServiceTest` | 5 | Staleness, duplicate resolution, audience, invalid dates, rejected queries |
| `ReadToolsServiceTest` | 6 | Empty/null roadmap, missing roadmap, malformed data rows, name filtering |
| `AlcoviaAgentToolsApplicationTests` | 1 | Context startup |

Run with `./mvnw test`.

## 9. Trade-offs and excluded scope

- No live LLM, MCP server, frontend, database, Docker or CI config: the brief restricts scope, and `ToolDispatcher` plus the service layer can be called directly by a future integration.
- No response `warnings` field or rewritten statuses; response shapes match `sample_calls.json` exactly and stored data is reported as found, with anomalies handled through classification rather than invented values.
- No masking of `forbidden` as `not_found`: unknown resources return `not_found`, existing resources outside scope return `forbidden`. The assignment lists both codes separately.
- Session starts read from the dataset are returned as stored (including UTC `Z` forms); only newly written reschedule times are normalized to the `meta.json` zone.
- Policy rules are applied to all roles, including coaches; the dataset does not define role-specific exemptions for rescheduling.
