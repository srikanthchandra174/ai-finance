# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

Private, single-user AI financial companion (Spring Boot 4.0 / Spring AI 2.0 / Java 21 / PostgreSQL). The LLM never does arithmetic: it picks a `@Tool`, deterministic Java calculators compute, and the LLM only explains. Amounts are in INR (Indian formatting, lakh/crore). See `README.md` for stack decisions, roadmap and phase scope (e.g. no React, Redis or RAG yet — don't add them).

## Commands

Machine-specific setup (local DB install, LLM provider in use) lives in the git-ignored `CLAUDE.local.md`.

- Run tests: `mvn test` / `mvn verify` (tests tagged `llm` are excluded)
- Golden LLM evaluation (real model, ~70 s): `mvn verify -Pllm-eval`. Needs Docker for Testcontainers, or point it at an existing throwaway DB with `-Deval.db.url=jdbc:postgresql://localhost:5432/finai_eval` (wiped per conversation; the IT refuses `/finai`). Cases live in `src/test/resources/golden/questions.json`; results vary run to run, so judge over several runs.
- Single test class / method: `mvn test -Dtest=SipCalculatorTest` / `mvn test -Dtest=SipCalculatorTest#methodName`
- DB: PostgreSQL database `finai`, via `docker compose up -d postgres` or a local install. Flyway creates the schema on app start.
- Run app: `mvn spring-boot:run` → http://localhost:8080 (form login with owner credentials)
- Other LLM providers: `-Dspring-boot.run.profiles=gemini` or `ollama` (OpenAI starter with a different base-url)
- Config: copy `.env.example` to `.env` (read directly via `spring.config.import`). Required: `FINAI_DB_PASSWORD`, `FINAI_LLM_API_KEY`, `FINAI_LLM_MODEL`, `FINAI_OWNER_PASSWORD`.
- `sample-data.http` holds sample API requests.

No linter is configured. The README says the Spring Boot/Spring AI wiring was never compiled; that is outdated — it builds, starts, and an end-to-end chat with DeepSeek tool calling works (tool results are recorded and the number checker runs).

## Architecture

Request flow: `ChatController` (`POST /api/chat`) → Spring AI `ChatClient` (built in `ai/config/AiConfig`) → LLM calls `FinanceTools` (`ai/tools`) → `ProfileService` (PostgreSQL) and the calculators in `calculation/` → reply.

Things that span multiple files:

- **Calculators are plain Java, no Spring annotations**, wired as beans only in `CalculationConfig`. New calculators must be added there and unit-tested without a Spring context. Rate handling goes through `RateConvention` (default `EFFECTIVE_ANNUAL` = CAGR, not monthly-divided-by-12); tests assert both conventions.
- **Verification layer:** `ToolCallRecorder` (ThreadLocal, started/finished in `ChatController`) captures every tool call (name, raw JSON arguments, Java result) for the request. Arguments come from the wrapping callbacks built by `ToolCallRecorder.recordingCallbacks(...)` in `AiConfig`; results from `ToolCallRecorder.record(...)` in each `FinanceTools` method — new tools must do the same. It relies on Spring AI 2.0 running blocking tool calls on the request thread (verified in `ToolCallingAdvisor.adviseCall`); `ToolCallRecorderTest` drives the real tool loop and fails if that changes. `NumberConsistencyChecker` flags any ₹ amount in the reply not found in tool results or user messages from this turn or the last 10 turns (`ConversationEvidence`, matching the 20-message chat memory). Text fields that echo real values (`inputsUsed`, `ChangeResult.before/after`) are marked `@NumericEcho`; other strings are not a number source.
- Retirement results carry both `additionalMonthlyInvestmentNeeded` (on top of current SIP) and `totalMonthlyInvestmentNeeded`; `ScenarioSet.summary` gives min/max per key field so the model never has to compute a range.
- **System prompt** lives in `src/main/resources/prompts/system-prompt.md` (loaded in `AiConfig`). It enforces save-confirmation and tool-use behavior; changes affect the trust guarantees.
- **Three separate memories:** in-memory `ChatMemory` window (20 messages, lost on restart); financial state only in PostgreSQL via tools (model must read current values, never rely on chat history); RAG is not built.
- **Persistence:** Flyway owns the schema (`db/migration/V1__personal_finance_schema.sql`); Hibernate runs with `ddl-auto: validate`, so entity changes need a new migration. All entity classes live in one `profile` package. Saves are upserts keyed by case-insensitive name; every write is logged to `profile_change_log`. Derived values (net worth, required SIP) are never stored. Assets/loans carry `as_of_date`, flagged stale after 90 days.
- **Security:** `auth/SecurityConfig` — form login, session, CSRF enabled (`CsrfController` exposes the token to the static `index.html` chat page), single owner from `finai.owner.*`.
- **Privacy constraint:** never enable DEBUG logging for `org.hibernate.SQL`, `org.hibernate.orm.jdbc.bind` or `org.springframework.ai` (they'd log finances/prompts); levels are pinned in `application.yml`.
- Return-based tools run 3 scenarios (8/10/12%) and must list assumptions/defaults used.
