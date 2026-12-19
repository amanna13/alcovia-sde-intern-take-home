# Alcovia Agent Tool Infrastructure

Backend tool-execution layer for the Alcovia AI assistant: eight LLM-callable tools over a single REST contract. The backend, not the model, enforces identity, relationship-based authorization, action safety, idempotency and audit logging. No frontend or chatbot.

![Architecture](docs/diagrams/architecture.png)

## Technology stack

- Java 21, Spring Boot 4.2.1 (Spring Web MVC, Bean Validation, Jackson 3)
- Maven wrapper (`./mvnw`), no local Maven required
- JUnit 5, Mockito, MockMvc
- JSON files behind `DataStore`, `ActionLogStore`, `IdempotencyStore` interfaces; no database, Docker or cache

## Prerequisites

JDK 21 only.

## Run

```bash
./mvnw spring-boot:run
```

Windows: `mvnw.cmd spring-boot:run`. Serves on port 8080. The supplied `data/` directory is read-only at runtime; state is seeded into `store/` (override with `--alcovia.store-dir=path`).

Tests:

```bash
./mvnw test
```

145 tests, 0 failures.

## API

All tools: `POST /tools/{tool_name}` with `{"caller_id", "role", "args"}`. Responses are always `{"ok":true,"data":{...}}` or `{"ok":false,"error":{"code","message"}}` (HTTP 200; a refusal is a tool answer, not a transport error). Error codes: `forbidden`, `not_found`, `invalid_request`, `needs_clarification`.

```bash
# List students visible to a parent
curl -s -X POST http://localhost:8080/tools/list_students \
  -H "Content-Type: application/json" \
  -d '{"caller_id":"P001","role":"parent","args":{}}'
# {"ok":true,"data":{"students":[{"student_id":"ST001","name":"Ishaan Verma","grade":8,"coach_id":"C01","status":"active"}]}}

# Unauthorized access is refused
curl -s -X POST http://localhost:8080/tools/get_roadmap \
  -H "Content-Type: application/json" \
  -d '{"caller_id":"P001","role":"parent","args":{"student_id":"ST002"}}'
# {"ok":false,"error":{"code":"forbidden","message":"You do not have permission to access this student."}}

# Reschedule with idempotency protection
curl -s -X POST http://localhost:8080/tools/reschedule_session \
  -H "Content-Type: application/json" -H "Idempotency-Key: move-s005-1" \
  -d '{"caller_id":"P014","role":"parent","args":{"session_id":"S005","new_datetime":"2026-12-28T17:30:00+05:30"}}'

# Tool catalog for the model
curl -s http://localhost:8080/tools

# Restore the original dataset and clear logs/idempotency
curl -s -X POST http://localhost:8080/reset
```

| Tool | Arguments | Result |
|---|---|---|
| `list_students` | `name` optional | Students in caller's scope |
| `get_roadmap` | `student_id` | Goals and milestones |
| `list_sessions` | `student_id`, `status` (`upcoming`/`past`) optional | Sessions sorted by start; classified by `meta.json` clock |
| `get_progress` | `student_id`, `from`, `to` optional | Progress entries in inclusive date range |
| `search_faqs` | `query` | Ranked, current, audience-filtered FAQ entries |
| `reschedule_session` | `session_id`, `new_datetime` | Updated session; guarded action |
| `escalate_to_coach` | `student_id`, `reason`, `summary` | Task with server-derived `coach_id` |
| `log_feedback` | `student_id`, `text` | Feedback record |

`Idempotency-Key` is accepted on the three action tools.

## What the data contains

- `meta.json.now` (`2026-12-21T10:00:00+05:30`, `Asia/Kolkata`) is the only clock. UTC `Z` session times are compared as instants.
- `S057` is duplicated in `sessions.json`; deduplicated in responses and updated consistently on write.
- Three progress dates use `DD/MM/YYYY` (`L006`, `L023`, `L042`); `L010` has `st003`; `ST011`'s name has leading whitespace.
- `S006` is `scheduled` but its start has passed; classification uses the timestamp, status is not rewritten.
- `internal_note` fields (including an instruction-injection string in `S010` and a private note in `S012`) are never returned.
- `ST008` has two parents (`P006`, `P007`); `P004` has two students; `ST013` is `paused`; `ST015` has no roadmap or progress.
- Duplicate FAQs: newest `updated_at` wins (`F017` over `F002`, `F018` over `F003`). Entries older than 365 days from `meta.now` are excluded. `audience: internal` entries are visible only to coaches.

## Permissions

`AuthorizationService` is the single authority. Teen: own record. Parent: students linked on either side of the parent/student relation. Coach: `student.coach_id` plus membership in the coach's `student_ids`. Unknown caller, unknown role or role mismatch returns `forbidden` with a generic message. Student/session relationships and the escalation coach are derived from the dataset; caller-supplied `coach_id`, `parent_id` or `role` arguments are ignored. Phone numbers, emails, parent lists and internal notes are not exposed.

## Action safety, idempotency and storage

- Reschedule rejects completed/cancelled/past sessions, paused students, non-future or offset-less datetimes, times under 12 hours away (FAQ `F017`), winter-break dates 30 Dec–3 Jan (`F016`), the fourth reschedule in a month (`F017`), and overlaps with the student's or mentor's other sessions. Same start time is a no-op.
- Idempotency records are persisted before mutation and marked complete after the audit append; retries replay, mismatched reuse returns `invalid_request`, concurrent duplicates execute once, interrupted records are reconciled on startup.
- `store/` uses temp-file + fsync + atomic rename with `.bak` fallback, a single open-process lock, fsynced JSONL audit appends, and deterministic reset from `data/`.

Full rationale, diagrams and failure handling are in [DECISIONS.md](DECISIONS.md). Diagram sources are in [docs/diagrams](docs/diagrams).
