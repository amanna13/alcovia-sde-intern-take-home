# Alcovia – AI Agent Tool Infrastructure

Spring Boot backend exposing eight LLM-callable tools over a single REST contract. The backend, not the model, enforces authentication, role/relationship authorization, action safety, idempotency and audit logging. Transport-independent services allow a future Spring AI / MCP layer to call the same business logic.

## Tech stack
Java 21, Spring Boot 4.2.1 (Spring Web MVC, Bean Validation, Jackson 3), Maven wrapper, JUnit 5, Mockito, MockMvc. Persistence is JSON files behind a `DataStore` interface (no database/container required).

## Prerequisites
JDK 21. No local Maven install needed (`./mvnw`).

## Start (single command)
```bash
./mvnw spring-boot:run
```
On Windows: `mvnw.cmd spring-boot:run`. The pristine dataset in `data/` is never modified; runtime state is seeded into `store/` (override with `--alcovia.store-dir=...`).

## API usage
```bash
curl -X POST http://localhost:8080/tools/list_students -H "Content-Type: application/json" \
  -d '{"caller_id":"P001","role":"parent","args":{}}'
# {"ok":true,"data":{"students":[...]}}

curl -X POST http://localhost:8080/tools/reschedule_session -H "Content-Type: application/json" \
  -H "Idempotency-Key: move-s005-1" \
  -d '{"caller_id":"P014","role":"parent","args":{"session_id":"S005","new_datetime":"2026-12-28T17:30:00+05:30"}}'
```
- `POST /tools/{tool_name}` – body `{caller_id, role, args}`; success `{ok:true,data}`; error `{ok:false,error:{code,message}}` with codes `forbidden`, `not_found`, `invalid_request`, `needs_clarification` (HTTP 200 envelope).
- `GET /tools` – all eight tool definitions (`name`, `description`, JSON `input_schema`).
- `POST /reset` – atomically restores `store/` from `data/`, clears `actions_log.jsonl` and `idempotency.json`.

Tools: `list_students`, `get_roadmap`, `list_sessions`, `get_progress`, `search_faqs`, `reschedule_session`, `escalate_to_coach`, `log_feedback`.

## Data findings & decisions
- `meta.json.now` (`2026-12-21T10:00:00+05:30`) is the only application clock; UTC `Z` times (e.g. S007) are compared as instants.
- `S057` is duplicated in `sessions.json` → deduplicated in responses. `L006/L023/L042` use `DD/MM/YYYY` → normalised to ISO for filtering/output. `L010` has `student_id: "st003"` → matched case-insensitively and normalised. `ST011` name has stray whitespace → trimmed.
- `S006` is `scheduled` but in the past (internal note admits the sheet was not updated) → classified as past by time; status is not fabricated.
- `S012`/`S010` `internal_note` contains private or injected text → never returned in any response; only public session fields and `summary_for_family` (blank → `null`) are exposed.
- `ST008` has two parents (P006, P007); both are authorised. `P004` has two students. `ST013` is `paused`; `ST015` has no roadmap or progress logs → `get_roadmap` returns `not_found`, progress returns `[]`.
- FAQ duplicates: newest `updated_at` wins (F017 over F002 for reschedule; F018 over F003 for refund). Entries older than 365 days from `meta.now` are treated as stale and excluded. `audience: "internal"` entries are returned only to coaches. No match → empty results, never invented.

## Permission assumptions
Central `AuthorizationService` validates `caller_id` + exact `role` against the dataset (unknown caller/mismatched role → `forbidden`). Teen: self only. Parent: students listed on the parent or student record. Coach: `student.coach_id` plus the coach's `student_ids`. Student-scope violations → `forbidden`; unknown student/session → `not_found`. Relationships and the escalation coach are always derived server-side; supplied `coach_id`/`parent_id` arguments are ignored.

## Action safety
- Reschedule requires: existing session, caller authorised for its student, `scheduled` status, not paused student, session start in future, new time strictly future, explicit UTC offset, at least 12 hours' notice (latest FAQ F017), no winter-break date (30 Dec–3 Jan, F016), no overlap with the student's or mentor's other sessions, and fewer than 3 successful reschedules for that student in the current month. Same instant as current start is a no-op (`ok:true`, unchanged). Completed/cancelled/past sessions are rejected.
- Escalation requires an accessible student, non-empty reason/summary (5–2000 chars) and an assigned coach found in `coaches.json` (else `needs_clarification`). Feedback requires non-empty text ≤ 2000 chars.

## Idempotency
Optional `Idempotency-Key` header on action tools: validated (`[A-Za-z0-9._:~-]{1,255}`), scoped by tool + authenticated caller + key, fingerprinted with SHA-256 over caller, role, tool and normalised args (equivalent UTC/offset datetimes match). Pending record is persisted before mutation, completed after audit append; same key + same request replays the stored response with no second audit; same key + different args → `invalid_request`; concurrent duplicates are serialised by the storage lock so only one executes. Failed actions do not consume the key. Interrupted pending records are reconciled on startup against the audit log and persisted session state. Without a key, identical feedback/escalations remain legitimate separate actions.

## File-storage limitations
Single-process only. A JVM-wide lock serialises mutations; writes use temp-file + fsync + atomic rename with a `.bak` recovery copy, and the action log is fsynced appends. There is no cross-file transaction, no multi-instance coordination and no exactly-once guarantee beyond the reconciliation described above. `DataStore`/`ActionLogStore`/`IdempotencyStore` are interfaces so PostgreSQL can replace JSON storage.

## Tests
```bash
./mvnw test
```
145 tests: MockMvc integration tests (sample calls, authorization matrix, all eight tools, rescheduling safety, idempotency/concurrency/restart, reset, adversarial security) plus Mockito/unit tests for clock, authorization, FAQ search, guards, storage recovery.
