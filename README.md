# AI Finance Companion — Phase 1

A private, single-user financial thinking partner. You talk to it in plain English; it reads your stored
profile, runs **deterministic Java calculations**, and the LLM only explains the results.

```
Browser chat ──► ChatController ──► ChatClient (Spring AI) ──► LLM picks a tool
                                         │                          │
                                         │                 FinanceTools (@Tool)
                                         │                   │            │
                                         │          ProfileService   Calculators (pure Java)
                                         │                   │
                                         │              PostgreSQL
                                         ▼
               reply + raw calculation results + NumberConsistencyChecker warnings
```

## What makes the answers trustworthy

| Risk | How this project handles it |
|---|---|
| LLM does arithmetic wrong | It never does. All numbers come from `calculation/` (plain Java, unit-tested). |
| LLM mis-copies or invents a number | `NumberConsistencyChecker` flags every ₹ amount in the reply that doesn't match a tool result or your own message. The UI shows the raw Java results under each reply. |
| "12 lakh" read as 12,000 | Write tools echo amounts in Indian format (`₹12,00,000 (12.00 lakh)`) and the prompt requires confirmation before saving. Every change goes to `profile_change_log`. |
| Corrections create duplicates | Saves are upserts keyed by name (case-insensitive unique index), so "actually it's 12 lakh" updates the same row. |
| False precision about the future | Return-based tools always run 3 scenarios (8/10/12% by default) and list every assumption and default used. |
| Stale data | Assets and loans carry an `as_of_date`; values older than 90 days are flagged. |

### One honest note on "12%"
`RateConvention.EFFECTIVE_ANNUAL` (default) treats 12% as a CAGR. Most online SIP calculators divide by 12
instead, which compounds to 12.68% a year and shows a bigger corpus. Example, ₹10,000/month for 10 years:
**₹22.40 lakh** (CAGR) vs **₹23.23 lakh** (online-calculator method). Both are tested; the CAGR version is
the consistent one when your return assumption comes from historical fund CAGRs.

## Verification status (read this)

- **Calculation engine + number checker: verified.** 32 tests pass. Expected values come from an independent
  closed-form implementation, and two match published figures (₹10L at 8.5% for 20 years = ₹8,678 EMI;
  ₹10k SIP at 12% for 10 years = ₹23,23,391).
- **Database schema: verified** on PostgreSQL 16 (tables, check constraints, unique names).
- **Spring Boot / Spring AI wiring: written against the Spring AI 2.0.1 docs but NOT compiled** — the
  environment it was written in could not download Maven dependencies. Expect possibly a few small fixes on
  the first `mvn verify`. The likeliest spots: Spring AI 2.0 package names in `AiConfig`/`FinanceTools`,
  and whether tool calls run on the request thread (if not, the calculation cards in the UI come back empty;
  the chat still works).

## Stack decisions

| Decision | Why | Alternative | Postpone? |
|---|---|---|---|
| Spring Boot 4.0 + Spring AI 2.0 | Boot 3.5 open-source support ended 30 June 2026; Spring AI 2.0 requires Boot 4 | Boot 3.5 + Spring AI 1.1 (no free patches) | — |
| One `profile` package instead of income/expense/asset/... packages | They share one service and one upsert rule; 7 packages of 2 files each is noise | Package per entity | Split when a module grows real logic |
| Calculators are plain Java, wired in `CalculationConfig` | Testable without Spring; reusable | `@Service` classes | — |
| Derived values (net worth, required SIP) are never stored | Can't go stale | Store and refresh | — |
| OpenAI starter for every provider | One code path; Gemini/Ollama/DeepSeek expose OpenAI-compatible APIs | Provider-specific starters | Switch to the Anthropic starter for Claude |
| In-memory chat window (20 messages) | Your real state is in PostgreSQL, not chat history | JDBC chat memory | Phase 2 |
| Form login + session + CSRF on | Nothing secret in JavaScript; single owner | JWT / OAuth | Only if you add mobile clients |
| Plain HTML chat page | Phase 1 is about correct answers, not UI | React | **Do not build the React dashboard yet** (Phase 5) |
| No Redis | Nothing to cache yet; calculations take microseconds | Redis | **Do not add yet** |
| No RAG | Tax/EPF/PPF rules need a sourced, dated knowledge base to be trustworthy | pgvector RAG | Phase 3 — until then the bot says it is unsure |

## Local setup (Windows)

1. **Java 21**: install Temurin 21 (adoptium.net). Check: `java -version`.
2. **Maven 3.9+**: or use IntelliJ's bundled Maven.
3. **Docker Desktop**: needed for PostgreSQL.
4. **Config**: copy `.env.example` to `.env` and fill it in. Spring Boot reads `.env` directly.
5. **Database**: `docker compose up -d postgres` (creates database `finai`, data kept in a Docker volume,
   bound to localhost only). Flyway creates the tables on first app start.
6. **Run**: `mvn spring-boot:run`, then open http://localhost:8080 and log in with your owner credentials.
7. **Tests**: `mvn test`.

### Choosing the LLM
Set `FINAI_LLM_API_KEY` and `FINAI_LLM_MODEL` in `.env`. Model names change often — check the provider's
current list rather than trusting any name written here. Use a model with reliable tool calling.

- OpenAI: no profile needed.
- Gemini: run with profile `gemini` (`mvn spring-boot:run -Dspring-boot.run.profiles=gemini`).
- Ollama: run with profile `ollama`. On a laptop without a GPU (i5, 16 GB), 7–8B models are slow and
  noticeably worse at tool calling. Fine for experiments, not for answers you rely on.
- Claude: replace `spring-ai-starter-model-openai` with `spring-ai-starter-model-anthropic` and set
  `spring.ai.anthropic.*`. No Java code changes, because everything depends on `ChatClient`.

## Using it

Try, in order:
1. "I'm 31, married, one daughter, moderate risk." → it should ask to confirm, then save.
2. "My take-home salary is 1.5 lakh a month." / "Rent is 25k, groceries 15k, both essential."
3. "I have 10 lakh in my HDFC savings account." → then "Actually, it's 12 lakh." → check
   `GET /api/profile/changes` shows an UPDATE, not a second asset.
4. "How am I doing financially?" / "Can I retire at 50 if I invest 30k a month?"

Every reply shows the raw Java results under "Calculated by Java", plus warnings for any number the model
produced on its own. If you see a warning, trust the Java numbers, not the sentence.

## Privacy and security

- Request bodies, SQL parameters and prompts are not logged (log levels pinned in `application.yml`).
- Your profile data **is sent to the LLM provider** when tools return it. Check the provider's data-retention
  terms, or use Ollama for full locality at the cost of answer quality.
- Test with fake numbers first. For real numbers, consider a separate login password and keep `.env` out of
  any cloud-synced folder.

## Roadmap

- **Phase 2**: JDBC chat memory, conversation summarisation, scenario comparison tool (A vs B vs C), goal
  planning tool (education, house), golden chat tests asserting which tool was called with which arguments.
- **Phase 3**: RAG over official sources (Income Tax Dept, EPFO, PFRDA, SEBI investor education, RBI) with
  `source`, `source_date` and `effective_date` on every chunk.
- **Phase 4**: Financial health score with transparent rules; insurance gap checks; rent vs buy; FIRE.
- **Phase 5**: React + TypeScript dashboard.
- **Phase 6**: Proactive insights. AWS (ECS Fargate, RDS, Secrets Manager) only if you need it off your laptop.
