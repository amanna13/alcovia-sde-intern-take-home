# Alcovia Agent Tool Infrastructure

Backend tool-execution layer for the Alcovia assistant: eight tools over one REST contract. Identity, relationship authorization, action safety, idempotency and audit logging are enforced by the backend, never trusted to the model. Java 21, Spring Boot 4.2.1, JSON files only.

![Architecture](docs/diagrams/architecture.png)

## Run (one command)

```bash
./mvnw spring-boot:run
```

Requires JDK 21 only. Windows: `mvnw.cmd spring-boot:run`. Listens on port 8080 (`PORT=9000 ./mvnw spring-boot:run` to override). `data/` is never modified; runtime state is seeded into `store/` and survives restarts.

### Running tests

```bash
./mvnw test
```

JUnit 5, Mockito and MockMvc. 145 test methods. Integration tests start the full Spring context against a test copy of `store/` and reset it before each test through `POST /reset`, so every case is independent.

The suite defines what "correct" means for this service: exact replay of every `sample_calls.json` case; the full role/relationship matrix including multi-parent, multi-child and fabricated IDs; timezone and data-normalisation cases; every reschedule refusal and policy limit; idempotency replay, mismatch, scoping, 12/16-thread concurrency and simulated restart; reset, backup recovery and adversarial cases including injection text, internal-note leakage and role/argument manipulation.

**Detail Testing Docs:** [Read the full test rationale and test-by-test coverage in docs/TESTING.md](docs/TESTING.md).

## API

`POST /tools/{tool_name}` with `{"caller_id", "role", "args"}`. Success is `{"ok":true,"data":{...}}`; errors are `{"ok":false,"error":{"code","message"}}` with `forbidden`, `not_found`, `invalid_request` or `needs_clarification`. All handled responses use HTTP 200. 
Optional `Idempotency-Key` header applies to the three action tools. `GET /tools` lists the eight definitions and JSON Schemas; `POST /reset` restores the dataset and clears logs and idempotency records.

```bash
curl -s -X POST http://localhost:8080/tools/list_sessions -H "Content-Type: application/json" \
  -d '{"caller_id":"ST001","role":"teen","args":{"student_id":"ST001","status":"upcoming"}}'

curl -s -X POST http://localhost:8080/tools/reschedule_session -H "Content-Type: application/json" \
  -H "Idempotency-Key: move-s005-1" \
  -d '{"caller_id":"P014","role":"parent","args":{"session_id":"S005","new_datetime":"2026-12-28T17:30:00+05:30"}}'
```

Tools: `list_students(name?)`, `get_roadmap(student_id)`, `list_sessions(student_id, status?)`, `get_progress(student_id, from?, to?)`, `search_faqs(query)`, `reschedule_session(session_id, new_datetime)`, `escalate_to_coach(student_id, reason, summary)`, `log_feedback(student_id, text)`.

## Findings, assumptions and decisions

This document records what was found in the supplied dataset, the rules derived from it, and the reasons behind each implementation choice. The code references point to the classes that enforce the rule. The full decision log is attached at [docs/DESIGN_NOTES.md](docs/DESIGN_NOTES.md).

- **Clock:** `meta.json.now` (`2026-12-21T10:00:00+05:30`, `Asia/Kolkata`) is the only clock. UTC `Z` starts are compared as instants (`S007` upcoming, `S008` past). Unchanged starts are returned as stored; rescheduled starts use the `meta.json` offset.
- **Data cleanup:** duplicate `S057` is served once and all copies updated on write; `DD/MM/YYYY` progress dates (`L006`, `L023`, `L042`), lowercase `st003` (`L010`) and padded `ST011` are normalised on read. `S006` is `scheduled` but in the past: classified by time, status not rewritten, not reschedulable.
- **Privacy:** `internal_note` is never returned (it contains an injected instruction in `S010` and a private note in `S012`). No phone, email, parent list or `logged_by` is exposed.
- **Relationships:** `ST008` has two parents (`P006`, `P007`); `P004` has two students; `ST013` is `paused` (reschedule refused); `ST015` has no roadmap (`not_found`) and no progress (`[]`).
- **FAQs:** duplicate questions resolve to newest `updated_at` (`F017` over `F002`, `F018` over `F003`). Entries older than 365 days are excluded; `audience: internal` is coach-only. No match returns `[]`; stop-word-only query returns `needs_clarification`.
- **Authorization:** teen sees self; parent sees students linked from either side; coach needs `student.coach_id` and membership in coach `student_ids`. Unknown caller or role mismatch returns generic `forbidden`; unknown student/session is `not_found`, existing but out of scope is `forbidden`. Escalation coach and all relationships come from the dataset; supplied `coach_id`, `parent_id`, `role` arguments are ignored. Same rules apply to every role.
- **Reschedule:** only `scheduled`, non-paused, future sessions; ISO datetime must carry an explicit offset. Enforces 12h notice (`F017`), no 30 Dec–3 Jan dates (`F016`), under 3 successful reschedules per student per calendar month (`F017`), no overlap with the student's or mentor's sessions (generic mentor-conflict message), and treats the current start as a no-op. Escalation needs a 5–2000 character summary and an assigned coach; feedback needs 1–2000 characters.
- **Idempotency:** header validated (`[A-Za-z0-9._:~-]{1,255}`), scoped by tool + caller + role; SHA-256 fingerprint over caller, role, tool and normalised args (equivalent UTC/+05:30 times match). Pending record is persisted before mutation and completed after audit; retries replay, mismatched reuse returns `invalid_request`, concurrent duplicates execute once, interrupted records reconcile on startup. Failed actions do not consume a key; without a key, identical escalations/feedback are legitimate separate actions.
- **Storage:** `store/` uses temp file + fsync + atomic rename with `.bak` fallback, one process lock, fsynced JSONL audit appends, deterministic reset from `data/`. Single-process only; no multi-file transaction or exactly-once claim beyond reconciliation.

**Detail Decision Choice Docs** [Read the full decision choices with class references and diagrams in docs/DESIGN_NOTES.md](docs/DESIGN_NOTES.md). 

*Diagrams:* [docs/diagrams](docs/diagrams) (architecture, action pipeline, authorization, reschedule rules, idempotency lifecycle, storage layout).
