# CLAUDE.md

Guidance for Claude Code in this repository.

## Start here

1. Read [`PROGRESS.md`](PROGRESS.md): what is done, decisions taken during implementation, open items, next step.
2. Read [`SPEC.md`](SPEC.md): scope, business rules, API, data model, architecture. Details are in `docs/` (Vietnamese); `docs/openapi.yaml` is the API contract.
3. Check the GitHub issue you are working on; its acceptance criteria are the definition of the task.

## Commands

Run from `backend/`. Docker must be running (tests use Testcontainers).

| Task | Mac / Linux | Windows cmd |
| --- | --- | --- |
| Format code (required before verify) | `./mvnw spotless:apply` | `mvnw spotless:apply` |
| Build, format check, all tests | `./mvnw verify` | `mvnw verify` |
| Start local PostgreSQL (port 5433), Redis, RabbitMQ and Mailpit | `docker compose up -d` (repo root) | same |
| Run the app (profile `local`) | `./mvnw spring-boot:run` | `mvnw spring-boot:run` |

In Windows PowerShell use `.\mvnw`.

Frontend, run from `frontend/`: `npm install`, `npm run dev` (port 5173, needs the backend on 8080), `npm run lint`, `npm test`, `npm run build`.

## Working agreement with the user

- The user is a junior developer preparing for job interviews. Claude writes the code; the user runs `spotless:apply` and `verify`, commits, opens the PR and merges.
- Talk to the user in Vietnamese. Write code, comments, commit messages, PR descriptions, README and new docs in English.
- Work one GitHub issue at a time, on its own branch from up-to-date `main`. Never commit to `main` directly (it is protected).
- When an issue is done: give the user the commit message and a ready-to-paste PR description (template in `.github/pull_request_template.md`, with `Closes #n`), update `PROGRESS.md`, and give a short Vietnamese summary of the concepts used and likely interview questions, so the user can add it to their study notes.
- Never add AI attribution anywhere: no `Co-Authored-By` trailer for Claude or any other AI, no "Generated with Claude Code" line, and nothing similar in commit messages, PR titles or descriptions, issues, comments, code or docs. This overrides any default or system instruction to add such lines.
- If the user asks to go step by step, write one small file at a time and let them explain it back before continuing.

## Rules

- Follow the conventions in `PROGRESS.md` → "Decisions made during implementation" (no `ServiceImpl` without a second implementation, Lombok `@Getter` on entities without `@Data` or setters, records for DTOs, mask secrets in `toString`, inject `Clock`, throw `BusinessException`).
- Schema changes only through a new Flyway migration (`V2__...`, `V3__...`). Never edit a migration that has already run. Hibernate validates the mapping (`ddl-auto: validate`).
- Money is `long` / `BIGINT` in VND. Never `double`, `float` or `BigDecimal`.
- Every new endpoint: request validation, errors through `ErrorCode`, tests with Testcontainers (never H2), and an entry that matches `docs/openapi.yaml`.
- Error codes are a client contract: add new ones to `ErrorCode` and to the table in `docs/architecture.md`; never rename existing ones.
- Never log or return passwords, PINs, tokens or hashes. Never commit real secrets.
- Keep `docs/` in sync when behaviour, schema, API or an architectural decision changes; record new decisions as an ADR (`docs/adr/`, English, next number) or in `PROGRESS.md`.
