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
| "12 lakh" read as 12,000 | Save tools only *propose* a change and echo it in Indian format (`₹12,00,000 (12.00 lakh)`). Java holds it until your next message is a clear yes, so the model cannot save on its own. If the model claims "saved" while the change is still pending, the UI shows a warning. Every change goes to `profile_change_log`. |
| Corrections create duplicates | Saves are upserts keyed by name (case-insensitive unique index), so "actually it's 12 lakh" updates the same row. |
| False precision about the future | Return-based tools always run 3 scenarios (8/10/12% by default) and list every assumption and default used. |
| Stale data | Assets and loans carry an `as_of_date` (always the day you saved it; the model cannot set it); values older than 90 days are flagged. |
| LLM subtracts results itself ("₹95,000 less at 8%") | Tools return the derived figures directly: min/max and the best-vs-worst `difference` per scenario set, and the inflation-adjusted gain for lumpsums. |

### One honest note on "12%"
`RateConvention.EFFECTIVE_ANNUAL` (default) treats 12% as a CAGR. Most online SIP calculators divide by 12
instead, which compounds to 12.68% a year and shows a bigger corpus. Example, ₹10,000/month for 10 years:
**₹22.40 lakh** (CAGR) vs **₹23.23 lakh** (online-calculator method). Both are tested; the CAGR version is
the consistent one when your return assumption comes from historical fund CAGRs.

## Verification status (read this)

- **Builds and runs.** `mvn verify` passes (120 unit tests). End-to-end chat with tool calling works against
  DeepSeek (`deepseek-chat`): tool results are recorded per request, shown in the UI, and checked by the
  number checker.
- **Calculation engine + number checker: verified.** Expected values come from an independent closed-form
  implementation, and two match published figures (₹10L at 8.5% for 20 years = ₹8,678 EMI; ₹10k SIP at 12%
  for 10 years = ₹23,23,391).
- **Tool calls run on the request thread** (Spring AI 2.0 `ToolCallingAdvisor`). `ToolCallRecorderTest` drives
  the real tool loop and fails if that ever changes.
- **Database schema: verified** on PostgreSQL 16 and 18 (tables, check constraints, unique names).
- **Real-model evaluation:** 13 golden conversations in `src/test/resources/golden/questions.json` check
  which tool was called with which arguments, the numbers in the tool results, forbidden phrases, number
  warnings and the database state after saves. Run with `mvn verify -Pllm-eval`. The model's replies vary
  between runs, so judge it over several runs. With DeepSeek, a typical run fails at most one or two cases. The most
  common failure is the model skipping a step in the save flow (for example, showing a preview without
  calling the propose tool). Java never saves without a confirmed proposal, but a correction can be left
  unsaved, so always check the "Calculated by Java" panel.

## Stack decisions

| Decision | Why | Alternative | Postpone? |
|---|---|---|---|
| Spring Boot 4.0 + Spring AI 2.0 | Boot 3.5 open-source support ended 30 June 2026; Spring AI 2.0 requires Boot 4 | Boot 3.5 + Spring AI 1.1 (no free patches) | — |
| One `profile` package instead of income/expense/asset/... packages | They share one service and one upsert rule; 7 packages of 2 files each is noise | Package per entity | Split when a module grows real logic |
| Calculators are plain Java, wired in `CalculationConfig` | Testable without Spring; reusable | `@Service` classes | — |
| Derived values (net worth, required SIP) are never stored | Can't go stale | Store and refresh | — |
| OpenAI starter for every provider | One code path; Gemini/Ollama/DeepSeek expose OpenAI-compatible APIs | Provider-specific starters | Switch to the Anthropic starter for Claude |
| Chat window (last 20 messages) stored in PostgreSQL | Conversations survive a restart; your real financial state is still read from the profile tables, never from chat history | In-memory window (lost on restart) | Done (Phase 2) |
| Older messages folded into a running summary with all amounts removed | Long conversations keep their context (topics, decisions, preferences) without the summary ever becoming a source of numbers the checker cannot verify | Larger window; summary with figures | Done (Phase 2); `FINAI_CHAT_SUMMARY_ENABLED=false` turns it off |
| Form login + session + CSRF on | Nothing secret in JavaScript; single owner | JWT / OAuth | Only if you add mobile clients |
| Plain HTML chat page | Phase 1 is about correct answers, not UI | React | **Do not build the React dashboard yet** (Phase 5) |
| No Redis | Nothing to cache yet; calculations take microseconds | Redis | **Do not add yet** |
| pgvector search over documents you add yourself | Tax/EPF/NPS rules need a sourced, dated knowledge base to be trustworthy | Automatic web fetching; Spring AI `VectorStore` (metadata as JSON, no required columns) | Done (Phase 3), off by default |

## Local setup (Windows)

1. **Java 21**: install Temurin 21 (adoptium.net). Check: `java -version`.
2. **Maven 3.9+**: or use IntelliJ's bundled Maven.
3. **PostgreSQL**: Docker Desktop with the bundled compose file, or a local PostgreSQL install.
4. **Config**: copy `.env.example` to `.env` and fill it in. Spring Boot reads `.env` directly.
5. **Database**: `docker compose up -d postgres` (creates database `finai`, data kept in a Docker volume,
   bound to localhost only), or create a `finai` database on your local install and point `FINAI_DB_URL`
   at it. Flyway creates the tables on first app start.
6. **Run**: `mvn spring-boot:run`, then open http://localhost:8080 and log in with your owner credentials.
7. **Tests**: `mvn test`. Real-model evaluation: `mvn verify -Pllm-eval` (uses Testcontainers, so it needs
   Docker; without Docker, add `-Deval.db.url=jdbc:postgresql://localhost:5432/finai_eval` to use a
   throwaway database, which is wiped for every conversation).

### Choosing the LLM
Set `FINAI_LLM_API_KEY` and `FINAI_LLM_MODEL` in `.env`. Model names change often — check the provider's
current list rather than trusting any name written here. Use a model with reliable tool calling.

- OpenAI: no profile needed.
- Gemini: run with profile `gemini` (`mvn spring-boot:run -Dspring-boot.run.profiles=gemini`).
- DeepSeek (tested): no profile needed; set `spring.ai.openai.base-url` to DeepSeek's API in `.env` and use
  `deepseek-chat`.
- Ollama: run with profile `ollama`. On a laptop without a GPU (i5, 16 GB), 7–8B models are slow and
  noticeably worse at tool calling. Fine for experiments, not for answers you rely on.
- Claude: replace `spring-ai-starter-model-openai` with `spring-ai-starter-model-anthropic` and set
  `spring.ai.anthropic.*`. No Java code changes, because everything depends on `ChatClient`.

## Official sources (knowledge base)

Off by default. Without it, or when nothing relevant is found, the bot says it is not certain about tax, EPF,
NPS or regulation.

1. In `.env` set `FINAI_KNOWLEDGE_ENABLED=true` and `FINAI_EMBEDDING_API_KEY` (an OpenAI key; it is used only
   for embeddings, whatever provider answers the chat).
2. Create a `knowledge/` folder in the project root (git-ignored). Put official documents in it as `.pdf`,
   `.txt` or `.md`. Scanned PDFs need OCR first.
3. Next to each document add `<file name>.properties`, for example `epf-withdrawal.pdf.properties`:

   ```properties
   source=EPFO
   title=EPF partial withdrawal rules
   url=https://www.epfindia.gov.in/...
   source-date=2026-01-15
   effective-date=2026-04-01
   ```

   `source` is `INCOME_TAX`, `EPFO`, `PFRDA`, `SEBI` or `RBI`, and `url` must be an https address on that
   body's own site. `source-date` is when it was published; `effective-date` is when the rule starts to apply.
   All five are required.
4. Restart the app. The log shows how many files were indexed and why any were rejected. The index mirrors the
   folder: changed files are re-indexed and removed files are dropped.

Each passage returned to the model carries its source, both dates, URL and page; you can see them under
"Calculated by Java". Amounts written in a passage are accepted by the number checker. Rates and percentages
are not checked, so compare them with the passage. A superseded document stays searchable until you remove it.

## Using it

Try, in order:
1. "I'm 31, married, one daughter, moderate risk." → it shows a preview and saves only after you say yes.
2. "My take-home salary is 1.5 lakh a month." / "Rent is 25k, groceries 15k, both essential."
3. "I have 10 lakh in my HDFC savings account." → then "Actually, it's 12 lakh." → check
   `GET /api/profile/changes` shows an UPDATE, not a second asset.
4. "How am I doing financially?" / "Can I retire at 50 if I invest 30k a month?"
5. "My daughter's college will cost 25 lakh in today's money, in 12 years. I've saved 3 lakh. How much
   should I invest each month?"
6. "I have 40 lakh left on my home loan at 8.5%, 15 years remaining. Should I prepay it with my 5 lakh bonus
   or invest the bonus?"

Every reply shows the raw Java results under "Calculated by Java", plus warnings for any number the model
produced on its own. If you see a warning, trust the Java numbers, not the sentence.

## Privacy and security

- Request bodies, SQL parameters and prompts are not logged (log levels pinned in `application.yml`).
- Your profile data **is sent to the LLM provider** when tools return it. Check the provider's data-retention
  terms, or use Ollama for full locality at the cost of answer quality.
- Chat text (your messages and the replies, last 20 per conversation) is stored in the `spring_ai_chat_memory`
  table, so it may contain amounts you typed. "Delete this chat" removes the current conversation for good;
  "New chat" keeps the old one. Conversations with no activity for 90 days are deleted automatically
  (`FINAI_CHAT_RETENTION_DAYS` in `.env`; 0 keeps them forever). Your financial profile is never deleted by this.
- With the knowledge base on, the search topic the model writes is sent to OpenAI, with amounts and rates
  removed in Java first. Your profile is not sent there. Document text is sent once, when indexed.
- Test with fake numbers first. For real numbers, consider a separate login password and keep `.env` out of
  any cloud-synced folder.

## Roadmap

- **Phase 2**: done. Conversation summarisation (messages leaving the 20-message window go into a running
  summary in `chat_summary`, amounts and rates removed in Java), side-by-side comparisons of two SIP, retirement or goal plans (`compareSipPlans`,
  `compareRetirementPlans`, `compareGoalPlans`; every gap is computed in Java, so the model never subtracts
  two plans), prepay-vs-invest comparison (`comparePrepayVsInvest`, with the break-even return), chat
  history across restarts (PostgreSQL, "New chat" button on the page), goal planning tool (`calculateGoalPlan`: education, house, car; works on a saved goal or on
  values from the chat) and golden chat tests asserting which tool was called with which arguments.
- **Phase 3**: done. Search over official documents (Income Tax Dept, EPFO, PFRDA, SEBI, RBI) with `source`,
  `source_date` and `effective_date` on every chunk. See "Official sources". PPF and other small-savings rates
  are published by bodies not on that list.
- **Phase 4**: Financial health score with transparent rules; insurance gap checks; rent vs buy; FIRE.
- **Phase 5**: React + TypeScript dashboard.
- **Phase 6**: Proactive insights. AWS (ECS Fargate, RDS, Secrets Manager) only if you need it off your laptop.
