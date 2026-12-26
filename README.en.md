# dev-belly

**Full-stack developer in training · Summer 2027 internships**

Data Science and Big Data Technology undergraduate at Central University of Finance and Economics.

[中文](README.md) · [Engineering overview](FOR_RECRUITERS.md) · [Run locally](START_HERE.md) · [Project index](CATALOG.md) · [Data workbenches](#data-workbenches)

## Three ways to explore my work

- **React and TypeScript** · [Run Personal AI Chat](https://github.com/dev-belly/personal-ai-chat#先试用再连接模型) without a key. Save a conversation and reload it. [See how the UI handles interrupted replies](https://github.com/dev-belly/personal-ai-chat/blob/main/lib/chat-state.ts).
- **Python and FastAPI** · [Open StatementTrace](https://dev-belly.github.io/StatementTrace/explorer/), choose Alphabet and move the filing cutoff back. The static snapshot hides unavailable figures. [Run the API locally](START_HERE.md#query-the-verified-financial-api).
- **Java and PostgreSQL** · [Follow a budget request in SpendGate](projects/spendgate/README.md) from approval to month-end close. [Read the integration tests](projects/spendgate/src/test/java/io/github/devbelly/spendgate/DeskIntegrationTest.java).

[Try CreditVintage in your browser](https://dev-belly.github.io/CreditVintage/score-compare/?example=sba&slots=1000). Two scores each select 1,000 of 10,000 loans for review. The lists share 920 loans. Change the budget to see how many recorded 24-month charge-offs each score captures.

<details>
<summary>More applications, source code and setup</summary>

| Project | Implemented behavior | Inspect |
| --- | --- | --- |
| **[Personal AI Chat](https://github.com/dev-belly/personal-ai-chat)** | Next.js 16.4 / React 19.3 / TypeScript 7 / AI SDK 7, with Dexie history and unsaved-work prompts, Streamdown / Shiki streaming Markdown, and two provider protocols | [Setup](https://github.com/dev-belly/personal-ai-chat/blob/main/README.md) · [Local history](https://github.com/dev-belly/personal-ai-chat/blob/main/docs/LOCAL_CONVERSATIONS.zh-CN.md) · [Architecture](https://github.com/dev-belly/personal-ai-chat/blob/main/docs/ARCHITECTURE.zh-CN.md) |
| **[StatementTrace](https://github.com/dev-belly/StatementTrace)** | Filter a verified financial snapshot by issuer and year, then trace free cash flow to its original filings in a static snapshot or via the local FastAPI service | [Online explorer](https://dev-belly.github.io/StatementTrace/explorer/) · [Run locally](START_HERE.md#query-the-verified-financial-api) · [Explorer code](https://github.com/dev-belly/StatementTrace/blob/main/src/statementtrace/data/explorer/explorer.js) |
| **[CreditVintage](https://github.com/dev-belly/CreditVintage)** | Try 48 synthetic cases in one tab. The local server adds SQLite event history and checks for concurrent edits | [Online case demo](https://dev-belly.github.io/CreditVintage/review/) · [Run locally](START_HERE.md#creditvintage-review-workbench) · [Review code](https://github.com/dev-belly/CreditVintage/blob/main/src/creditvintage/reviews.py) |
| **[WeCom Agent](https://github.com/dev-belly/wecom-agent-platform)** | React contract filters and FastAPI pagination with index-version checks and source page references | [Live demo](https://dev-belly.github.io/wecom-agent-platform/?view=contracts) · [API and tests](FOR_RECRUITERS.md#复核对账与合同查询) |
| **[PITBridge](https://github.com/dev-belly/PITBridge)** | Browser interaction, URL state, JSON download and independent Python / SQLite replay | [Try it](https://dev-belly.github.io/PITBridge/try/) · [Replay](START_HERE.md#download-and-replay-your-browser-scenario) |
| **[LedgerX](https://github.com/dev-belly/LedgerX)** | Import JSONL batches, inspect replay receipts and balanced postings, and download a reconciliation snapshot | [Local workbench](START_HERE.md#ledgerx-reconciliation-workbench) · [Batch implementation](https://github.com/dev-belly/LedgerX/blob/main/src/ledgerx/ingestion.py) |
| **[NetworkClear](https://github.com/dev-belly/NetworkClear)** | Compare debt-clearing scenarios and inspect recovery ratios, cascade defaults, and outside creditor losses by institution | [Online clearing explorer](https://dev-belly.github.io/NetworkClear/) · [Clearing engine](https://github.com/dev-belly/NetworkClear/blob/main/src/networkclear/engine.py) |

Personal AI Chat starts with fixed local replies.

Run [SpendGate](projects/spendgate/README.md) for concurrent approvals, month-end reconciliation and CSV export in Java and PostgreSQL. Use [DataGate](projects/datagate/README.md) to check the export against control totals and replay the accepted release.

</details>

## Data workbenches

Open `index.html` in each linked workbench folder to filter the saved evidence, inspect a record, or export results offline.

| Project | Browser workflow |
| --- | --- |
| **TradeForge** | [Compare 18 fee and latency scenarios and break down execution costs](https://github.com/dev-belly/TradeForge/tree/main/docs/workbench) |
| **AuditLens** | [Filter 300 review vouchers and inspect the selection and risk evidence](https://github.com/dev-belly/AuditLens/tree/main/docs/workbench) |
| **ControlTrace** | [Trace automated control findings to timestamped source records](https://github.com/dev-belly/ControlTrace/tree/main/docs/workbench) |
| **NetworkClear** | [Explore 15 stress cases, cascades and exact clearing payments](https://github.com/dev-belly/NetworkClear/tree/main/docs/workbench) |
| **StressAtlas** | [Compare tail losses and attribute expected shortfall to sectors](https://dev-belly.github.io/StressAtlas/workbench/) · [Source](https://github.com/dev-belly/StressAtlas/tree/main/demo/workbench) |
| **AlphaForge** | [Compare 22 model and cost cases with the audited label cutoffs](https://dev-belly.github.io/alphaforge/workbench/) · [Source](https://github.com/dev-belly/alphaforge/tree/main/docs/workbench) |
| **Investor Network GNN** | [Compare saved model results and examine test-edge ablations by seed](https://github.com/dev-belly/investor-network-gnn/tree/main/docs/workbench) |
| **LedgerX** | [Run the local batch import, retry and journal reconciliation demo](START_HERE.md#ledgerx-reconciliation-workbench) |

## Selected work

### [StatementTrace](https://github.com/dev-belly/StatementTrace)

**Why can profit rise much faster than free cash flow?**

Compare Apple, Microsoft and Alphabet across six issuer-years, using 24 curated SEC filing facts. Alphabet's profit grew **35.67%**, while FCF grew **4.70%**. An exact cash-flow bridge explains the contributions of operating cash flow and cash capex.

Inspect source lineage, fiscal windows, exact values and Python/SQL arithmetic. Historical filed-date cutoff: 2025-02-05. Fiscal windows differ; FCF means CFO minus cash capex.

[Report](https://dev-belly.github.io/StatementTrace/cashflow/) · [Source facts](https://github.com/dev-belly/StatementTrace/blob/main/examples/cashflow/source_facts.csv) · [SQL](https://github.com/dev-belly/StatementTrace/blob/main/src/statementtrace/data/cashflow_compare.sql)

[Continue from profit to CFO](https://dev-belly.github.io/StatementTrace/cashflow/profit-bridge/en/): six reconciled issuer-years, tax/acquisition/lease boundaries, 116 selected values and eight explicit missing fields; 144 exact Python/SQLite checks.

### [CreditVintage](https://github.com/dev-belly/CreditVintage)

**Does a better probability estimate make a better review queue?**

On **35,000 observed SBA loans**, separate training, calibration and later funding cohorts expose a tradeoff between probability error, ranking and event capture at the same review capacity. Saved predictions support independent SQL analysis.

Retrospective funding-cohort research with mature outcome windows. The final source snapshot lacks historical publication and revision records.

[Compare budgets](https://dev-belly.github.io/CreditVintage/sba-brief/en/) · [Study](https://github.com/dev-belly/CreditVintage/blob/main/docs/SBA_CREDIT.md) · [SQL exercise](https://github.com/dev-belly/CreditVintage/blob/main/docs/SBA_REVIEW_SQL.md)

### [PITBridge](https://github.com/dev-belly/PITBridge)

**Was that information available when the decision was made?**

Change an invoice's arrival time, inspect the selected revision, then download the scenario and replay it in Python. Separate event time from knowledge time; check SQLite against a separate Python path. Small synthetic examples make the temporal rules visible.

[Try one timestamp](https://dev-belly.github.io/PITBridge/try/) · [Replay a scenario](START_HERE.md#download-and-replay-your-browser-scenario) · [Implementation](https://github.com/dev-belly/PITBridge/blob/main/src/pitbridge/core.py)

## Engineering behind the research

| Route | Implemented behavior | Inspect |
| --- | --- | --- |
| Financial pipeline | Polars → Parquet → DuckDB → dbt; 138 exact field comparisons per SQL route | [Pipeline](https://github.com/dev-belly/StatementTrace/blob/main/docs/WAREHOUSE.zh-CN.md) |
| Typed research API | Six read-only FastAPI/Pydantic routes, bounded pagination and exact money strings | [API](https://github.com/dev-belly/StatementTrace/blob/main/docs/API.zh-CN.md) |
| Model comparison | Six audited session-split folds; five methods, three model seeds and two cost scenarios | [AlphaForge refit](https://dev-belly.github.io/alphaforge/research-comparison/) |
| Audit workflow | Explainable risk ordering and source-bound review workpapers | [AuditLens](https://github.com/dev-belly/AuditLens) |
| Execution analysis | C++20 order book, Python costs and a public-depth hypothetical matching case | [TradeForge](https://github.com/dev-belly/TradeForge/blob/main/docs/PUBLIC_MARKET_CASE.md) |

The pipeline and local API use the same 24 curated facts. Arithmetic parity does not independently verify transcription; production scale is unmeasured.

<details>
<summary>Research bench and implementation history</summary>

- [CurveShift curve laboratory](https://dev-belly.github.io/StressAtlas/curveshift/): parallel DV01 neutrality can leave curve-shape risk.
- [AlphaForge session-split refit](https://dev-belly.github.io/alphaforge/experiments/real-sp500-session-v2/): the same 840,736-row supervised dataset, 22 retained cases and six audited training-label boundaries. Ridge's Sharpe is below the equal-weight baseline. Historical membership and publication-time limits remain explicit.
- [All 19 projects](CATALOG.md) · [First-run guide](START_HERE.md) · [Priorities](OPEN_SOURCE_ROADMAP.zh-CN.md).
- [Validation archive](PROJECT_REVIEW.md) · [Changelog](CHANGELOG.md) · [Contributing](CONTRIBUTING.md).

</details>
