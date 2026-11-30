# Start here / 从这里开始

## Run the full-stack chat application / 运行全栈聊天应用

Use Node.js 22.18 or later and start from a new checkout.

```bash
git clone https://github.com/dev-belly/personal-ai-chat.git
cd personal-ai-chat
npm ci
npm test
npm run dev
```

Open `http://localhost:3000`. The default local demo uses fixed browser replies;
it needs no access token or model key. Send a message, cancel a pending reply,
retry, then start a new conversation. To inspect the production HTTP boundary:

```bash
npm run build
npm run check:http
```

The HTTP check starts Next.js and a local model fixture on loopback addresses.
It checks authorization, invalid requests, error responses and usable reply text
without contacting a model provider. The optional real model connection and
Cloudflare Workers deployment are described in the
[project README](https://github.com/dev-belly/personal-ai-chat/blob/main/README.md).
构建和本地 HTTP 验证不会发布网站；部署需要单独配置。

## Read a financial research study

[Open profit versus cash](https://dev-belly.github.io/StatementTrace/cashflow/): compare three issuers, follow the cash-flow bridge and download the source rows. This is a historical FY2023–FY2024 case with different fiscal windows, not a live market screen. [中文简报与财务解释](https://github.com/dev-belly/StatementTrace/blob/main/docs/CASHFLOW_STUDY.zh-CN.md).

After cloning [StatementTrace](https://github.com/dev-belly/StatementTrace), use the repository root:

```bash
python -m pip install -e .
python -m statementtrace compare --out output/cashflow
python -m statementtrace verify-comparison output/cashflow
python -m http.server 8000 --directory output/cashflow
```

Open `http://localhost:8000`. The packet runs offline after installation. For an earlier cutoff, add `--as-of 2025-02-04` to `compare` and choose a new output directory: Alphabet is unavailable because this packet only contains its later filing.

### Run the financial data stack

In the same StatementTrace checkout, install [uv](https://docs.astral.sh/uv/), then:

```bash
uv sync --locked --extra warehouse --extra dbt --extra dev
uv run --locked statementtrace warehouse --out output/warehouse
uv run --locked statementtrace verify-warehouse output/warehouse
uv run --locked python scripts/check_warehouse_dbt.py output/warehouse
```

Polars writes typed Zstd Parquet; DuckDB computes the financial mart; dbt builds
three models and runs 21 data tests. The script checks 138 fields against Python
and requires a deliberately future-filed source row to fail the cutoff test.
Use a new or empty output directory. [中文讲解、精度规则与手动 dbt 命令](https://github.com/dev-belly/StatementTrace/blob/main/docs/WAREHOUSE.zh-CN.md).

### Query the verified financial API

[Open the online explorer](https://dev-belly.github.io/StatementTrace/explorer/?symbol=GOOGL&period=2024) and switch the filing cutoff from February 5 to February 4, 2025. Alphabet's figures become unavailable under the earlier snapshot. Select the free cash flow amount at the later cutoff to inspect both source facts.

In the StatementTrace checkout, use a new output directory:

```bash
uv sync --locked --extra warehouse --extra api --extra dev
uv run --locked statementtrace warehouse --out output/api-demo
uv run --locked statementtrace serve-warehouse output/api-demo
```

Open `http://127.0.0.1:8000/explorer/?symbol=AAPL&period=2024` and select free
cash flow to inspect operating cash flow, capital spending and the original
filings. The address retains the selected issuer and year. Open
`http://127.0.0.1:8000/docs` for the interactive API documentation, or query
`http://127.0.0.1:8000/v1/cashflow?symbol=GOOGL&period=2024` directly.
Amounts are exact integer strings; `/v1/facts` retains filing dates, accession,
fact ID and source URL. A fixed snapshot supports pagination and concurrent reads.
Unknown/duplicate parameters are rejected. Build another packet and restart to
change its cutoff. This is a local service, separate from the static Pages report.
[中文接口指南](https://github.com/dev-belly/StatementTrace/blob/main/docs/API.zh-CN.md) ·
[HTTP examples](https://github.com/dev-belly/StatementTrace/blob/main/examples/api/requests.http).

## Run the review, ledger and contract demos

### CreditVintage review workbench

[Try the browser demo](https://dev-belly.github.io/CreditVintage/review/) with 48 synthetic cases. Claim a case, resolve it with a reason and evidence reference, then reopen it and inspect the recorded actions. The demo saves changes in the current browser tab.

From a current [CreditVintage](https://github.com/dev-belly/CreditVintage)
checkout with a Python 3.12+ virtual environment active, run the following
commands. Use new output paths for a fresh trial.

```bash
python -m pip install -e .
creditvintage analyze docs/demo --out outputs/browser-analysis
creditvintage review-init outputs/browser-analysis --db outputs/browser-reviews.sqlite
creditvintage review-web outputs/browser-reviews.sqlite
```

Open the printed loopback URL. Choose a synthetic case, enter a test reviewer
name and save a `claim`. Refresh the page to see the saved case history.
Open the same case in two tabs before a change to see how the older case version
is rejected. [Review workflow](https://github.com/dev-belly/CreditVintage/blob/main/docs/REVIEW_WORKFLOW.md).

### Compare two CreditVintage deliveries

Download the later snapshot using **Download example ZIP**. Expand **Compare
deliveries** to download the earlier snapshot using **Download baseline ZIP**.
Copy the two SHA-256 digests from **Snapshot checkpoints**.
[Completed sample](https://dev-belly.github.io/CreditVintage/review/#evidence).

Install the CreditVintage 0.9.0 wheel in a Python 3.12+ virtual environment.
Start the reader from the same environment. [Wheel installation](https://github.com/dev-belly/CreditVintage/blob/v0.9.0/docs/releases/v0.9.0.md).

```bash
python -m creditvintage review-web
```

Open the printed loopback URL and expand **Choose deliveries**. Give the reader
the earlier and later ZIPs with their matching checkpoints. The comparison
shows one new decision and a change from **In review · v1** to
**Resolved · Escalated · v2**. Expand **Inspect new actions** to see the reason
and evidence reference. The two downloads contain the queue and review journal
needed to reproduce the comparison.

Click **Download comparison receipt** in the public example or local reader.
Save the JSON with both ZIPs and use their filenames in this command.

```bash
python -m creditvintage compare-reviews baseline.zip current.zip --check-receipt comparison.json
```

The command replays both ZIPs and returns `receipt_verified` as `true` when
the digests, event counts and case changes match the receipt.
[Delivery walkthrough](https://github.com/dev-belly/CreditVintage/blob/main/docs/REVIEW_DELIVERY.md).

### LedgerX reconciliation workbench

From a current [LedgerX](https://github.com/dev-belly/LedgerX) checkout with a
Python 3.11+ virtual environment active, run these commands with a new journal name.
Use port 8766 to keep it separate from the review workbench.

```bash
python -m pip install -e .
ledgerx web browser-demo-ledger.jsonl --port 8766
```

Open the printed loopback URL. Choose **Load example** and press **Import batch**
twice. The first receipt shows three appended events and one reused input.
The second shows zero appended events and four reused inputs. Select `fill-002`
in the journal to see the postings for the sale. **Download snapshot** saves the
current reconciliation and recent entries as JSON.
[Sample event feed](https://github.com/dev-belly/LedgerX/blob/main/examples/ingestion_events.jsonl).

### NetworkClear clearing explorer

Open [NetworkClear](https://dev-belly.github.io/NetworkClear/) and compare
`anchor-050-pct` with an unshocked or funded scenario. Filter for institution
`A` to see its payment and exact recovery fraction. Download the scenario and
payment CSVs to inspect the matching evidence. The scenarios use synthetic
institutions.

### WeCom Agent contract search

Open the [online contract demo](https://dev-belly.github.io/wecom-agent-platform/?view=contracts)
to see the first ten of twelve synthetic matches. Select **下一页** to see the
last two with their source pages. Search `DEMO-001` to see a single result.

From a current [WeCom Agent](https://github.com/dev-belly/wecom-agent-platform)
checkout, use Node.js 22.12 or later.

```bash
cd web
npm ci
npm run dev
```

Open `http://localhost:5173/wecom-agent-platform/?view=contracts` to run the same
sample locally. Live queries page through the same index version and prompt
for a fresh search if that version changes.
[Demo and Live setup](https://github.com/dev-belly/wecom-agent-platform/blob/main/README.md#浏览器合同查询).

## Try in your browser

**Why can't a February decision use an invoice correction that arrived in April?**
Open the [no-install invoice lesson](https://dev-belly.github.io/PITBridge/try/).
It runs immediately in your browser without an account, Python or a dataset.

1. Choose the three presets and check the expected selections below.
2. Change the correction's ingestion time or the decision time; compare the
   availability-aware value with the deliberately wrong event-date join.
3. Use **Copy this scenario** to keep a link to the exact two timestamps.
   The inputs stay in the browser; the link stores them in its URL fragment.
4. Choose **Download this case · JSON** to keep those exact inputs and
   [replay the scenario locally](#download-and-replay-your-browser-scenario).

| Default decision | Expected selection |
| :--- | :--- |
| February 1 | Missing: neither version was available yet |
| February 15 | Original invoice, 100,000 CNY |
| April 15 | Corrected invoice, 135,000 CNY |

浏览器案例先选择固定的三次决策，再修改入库或决策时点。
金额和日期都是合成输入，用于解释规则，不代表真实客户或回测收益。
这是固定两版本案例的教学镜像；CI 将 71 个场景与 SQLite、独立 Python 实现核对。

### Download and replay your browser scenario

The download contains two synthetic invoice revisions, your current decision
and the 90-day rule. Invalid timestamps remove the download; valid edits retain
their exact microseconds. It is an input file, not an already-verified report.

After the [checked-wheel installation](#pitbridge-historical-feature-selection),
move `pitbridge-scenario.json` into your first-run folder beside `.venv`.
Use a new report directory for each trial. Linux / macOS:

```bash
.venv/bin/python -m pitbridge build --inputs pitbridge-scenario.json --out scenario-report
.venv/bin/python -m pitbridge verify --out scenario-report
```

Windows PowerShell:

```powershell
.\.venv\Scripts\python.exe -m pitbridge build --inputs pitbridge-scenario.json --out scenario-report
.\.venv\Scripts\python.exe -m pitbridge verify --out scenario-report
```

At decision `2026-04-03T00:00:00Z`, an ingestion one microsecond later selects
`invoice-v1` / 100,000; exact equality selects `invoice-v2` / 135,000. Inspect
`snapshots.csv` beside the browser value. The public v0.2.3 wheel accepts this
JSON contract. [Source example and scope](https://github.com/dev-belly/PITBridge/blob/main/examples/README.md#replay-a-downloaded-browser-scenario).

### Run the Python API in a notebook

The [Colab notebook](https://colab.research.google.com/github/dev-belly/PITBridge/blob/main/examples/decision_time.ipynb)
runs the actual package: choose **Run all** in a fresh Python runtime. Its first
cell installs an exact source snapshot, followed by the original selections,
an editable scenario and a precision-rejection example. Colab may require
sign-in and network access; the direct lesson above avoids that setup.

[Preview the notebook on GitHub](https://github.com/dev-belly/PITBridge/blob/main/examples/decision_time.ipynb) ·
[Report a trial result or a blocked step](https://github.com/dev-belly/PITBridge/issues/new?template=trial_feedback.md).
For local reports or CSV inputs, continue with the installation paths below.

### Compare credit review budgets

Open the [English SBA credit study](https://dev-belly.github.io/CreditVintage/sba-brief/en/)
in a browser. Select the same 500, 1,000 or 2,000 review slots for each method;
compare the events found, the precision and the share of all events captured.
At 1,000 slots, raw Logistic finds **26 of 89** recorded events: precision is
**26/1,000**, while event capture is **26/89**. Those denominators answer
different questions. The full report, code, source and saved predictions are
linked from the study.

Use the visible **中文 / English** link to change language without losing the
selected capacity. **Copy this comparison link** retains both language and
capacity; the static table remains readable when JavaScript is disabled.
中文版可直接打开[同一份交互速览](https://dev-belly.github.io/CreditVintage/sba-brief/)。

这是 35,000 笔真实放款记录中的 10,000 笔后期测试样本；历史最终快照缺少
首次发布和修订记录。这里展示回溯结果，不推断避免了多少坏账。

### Inspect a filing cutoff

Open [StatementTrace FY2024 before filing](https://dev-belly.github.io/StatementTrace/#as_of=2024-10-31&period=2024),
then [the same year after filing](https://dev-belly.github.io/StatementTrace/#as_of=2024-11-01&period=2024).
No account, installation or upload is needed.

1. At the October 31 cutoff, identify the missing inputs; missing does not mean zero.
2. At the November 1 cutoff, find free cash flow of **USD 108,807 million**,
   inspect operating cash flow minus capex, then follow the selected facts to the SEC filing.
3. Change a selector and open or copy **Link to this view**. The address keeps
   the cutoff/year; reopening it or using Back/Forward restores that panel.
4. Choose **Download these metrics · CSV** to keep just that panel's nine rows.
   Compare the cutoff/year and missing statuses with the page. For Excel, import
   UTF-8 and keep `as_of`, `period` and `exact` as text; the exact FCF value is
   `108807000000/1` USD, while `display` is rounded. **All metrics CSV** retains
   all 54 rows and the full report still provides source facts and lineage.
5. Choose **Download selected facts · CSV** for that panel's eleven facts,
   including missing rows, filing dates, accessions, full fact IDs and SEC links.
   Keep `value_usd`, `accession` and `fact_id` as text when importing. Save FY2023
   and FY2024 at one cutoff: their safe period identifiers keep both filenames
   distinct. Growth can also use a prior-period revenue input; follow **Full
   lineage** in the complete report for that input.

这是从 Apple 2023/2024 年报手工整理的 33 条公开记录，不是原样 API 下载。
截止日采用 SEC 申报日期，不推断盘中可得或投资收益；两个视图使用同一份数据。
可继续看 [期间、单位和指标合同](https://github.com/dev-belly/StatementTrace/blob/main/docs/METHODOLOGY.md)。

## Try a project

想先看真实日期跨期研究，可打开 [SBA 35,000 笔贷款](https://dev-belly.github.io/CreditVintage/sba-credit/)；
原有静态公开数据仍可打开 [UCI 信贷比较](https://dev-belly.github.io/CreditVintage/public-credit-comparison/)
或按其[源码实验说明](https://github.com/dev-belly/CreditVintage/blob/main/docs/PUBLIC_CREDIT_COMPARISON.md)复跑。
五次比较需要从当前源码仓库运行示例，数据与加载器复用包内实现。
下方固定版本安装路线可运行 3 万条信用卡对照、单次公开校准实验和合成事件 SQL 演示，分别解释三者口径。

The checked-wheel routes work from a new directory, without Git or a source checkout.
The separate [SBA SQLite exercise](#creditvintage-replay-sba-review-budgets-in-sqlite)
below explicitly uses Git and a pinned source checkout.
Python 3.12+ is required for both paths below; PITBridge alone supports 3.11+.
Installation needs internet access; the synthetic and bundled public examples then run offline.
Use your virtual environment's Python directly; activation is unnecessary.

下面任选一条路径。使用新的空目录；重复试用时换一个目录名。
如果某一步报错，先停止并保留错误信息。包内不包含仓库的全部示例文档，
所以这里生成自己的报告，再核验生成的结果。

| First task | Result to inspect | Pinned source or checked release |
| :--- | :--- | :--- |
| **PITBridge:** see how late information changes historical feature selection | An offline report with source records, missingness reasons and an unsafe baseline | [v0.2.3 checked wheel](https://github.com/dev-belly/PITBridge/releases/tag/v0.2.3) |
| **CreditVintage:** validate observed loans on later funding cohorts | A dated-loan report, all three model results and a label-free queue | [v0.8.2 checked wheel](https://github.com/dev-belly/CreditVintage/releases/tag/v0.8.2) |

The URLs select the checked PITBridge v0.2.3 and CreditVintage v0.8.2 wheels.
Each is the artifact verified by main CI, with commit/version and SHA-256
evidence attached to its release. PITBridge's exact source commit is recorded in
[its release manifest](https://github.com/dev-belly/PITBridge/releases/download/v0.2.3/release-manifest.json).
The CreditVintage version check below prints `0.8.2`;
the [release notes](https://github.com/dev-belly/CreditVintage/releases/tag/v0.8.2)
describe recoverable input initialization and its installed checks. Observed SBA funding-cohort
validation, coverage rules, diagnostics, input distributions and monitoring preflight
remain available. PITBridge has no
third-party runtime dependencies; CreditVintage pins its numerical dependencies.
These commands do not promise identical floating-point output across environments.
Follow each project's README for adapters and full tests.

**Validation updates · 2026-10-28:** CreditVintage v0.8.1 includes the
[credit-number boundaries and repaired optional integration](PROJECT_REVIEW.md#temporal-precision-and-credit-input-boundaries--2026-10-28),
plus [controlled errors for malformed evidence](https://github.com/dev-belly/CreditVintage/pull/39).
PITBridge v0.2.1 rejects timestamps finer than a microsecond before selection;
it also checks the exact cutoff and a one-microsecond-late record when the
wheel is installed. The older v0.2.0 wheel can truncate excess digits; saved
normalized records cannot restore digits already discarded. See the
[timestamp contract](https://github.com/dev-belly/PITBridge/blob/v0.2.1/docs/DATA_CONTRACT.md).

### PITBridge: historical feature selection

**Windows PowerShell**

```powershell
mkdir pitbridge-first-run
cd pitbridge-first-run
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install "https://github.com/dev-belly/PITBridge/releases/download/v0.2.3/pitbridge-0.2.3-py3-none-any.whl"
.\.venv\Scripts\python.exe -m pitbridge demo --out report
.\.venv\Scripts\python.exe -m pitbridge verify --out report
```

**Linux / macOS**

```bash
mkdir pitbridge-first-run
cd pitbridge-first-run
python3 -m venv .venv
.venv/bin/python -m pip install "https://github.com/dev-belly/PITBridge/releases/download/v0.2.3/pitbridge-0.2.3-py3-none-any.whl"
.venv/bin/python -m pitbridge demo --out report
.venv/bin/python -m pitbridge verify --out report
```

Open `report/report.html`. The fixed synthetic fixture has **11 observations,
15 decisions and 45 feature lookups**. Its event-only baseline uses future
knowledge in **11 selections**; the full contract changes **16 selections**,
also accounting for freshness and tombstones. These are fixture counts, not a
measured leakage rate in real financial data. The verifier checks file digests
and independently replays the selections.

v0.2.3 preserves previous reports: `demo`, `build`, `rolling-demo` and
`aggregate` require a new or empty output directory. Reusing `--out report`
returns exit 2 without changing its files. Keep the first result and use a
different path, such as `report-next`, for another trial. After an I/O
interruption, inspect partial files separately and retry in a fresh directory.

查看 `report/snapshots.csv` 的来源与可用时间，再与 `report/comparison.csv` 对照。
接下来可试 [一张发票、三次决策](https://github.com/dev-belly/PITBridge/blob/main/examples/README.md)，
或阅读 [输入规则](https://github.com/dev-belly/PITBridge/blob/main/docs/DATA_CONTRACT.md)。

The checked PITBridge wheel also accepts your own three CSV tables without
pandas. Prepare `observations.csv`, `decisions.csv` and `specs.csv` using the
[exact CSV contract](https://github.com/dev-belly/PITBridge/blob/v0.2.3/docs/CSV_INPUTS.md),
then run `python -m pitbridge build --csv-dir my-tables --out my-report` and
`python -m pitbridge verify --out my-report` with the environment's Python above.
Use `aggregate --csv-dir` with `rolling_specs.csv` for rolling features.
Invalid rows fail before output creation; source JSON retains the original IDs.

### PITBridge: create editable CSV inputs

After the [v0.2.3 installation above](#pitbridge-historical-feature-selection),
generate a complete case without Git or a dataset download. Use new input and
report directories; `init-csv` refuses existing paths.

**Windows PowerShell**

```powershell
.\.venv\Scripts\python.exe -m pitbridge init-csv --out inputs/scalar
.\.venv\Scripts\python.exe -m pitbridge build --csv-dir inputs/scalar --out csv-report
.\.venv\Scripts\python.exe -m pitbridge verify --out csv-report
```

**Linux / macOS**

```bash
.venv/bin/python -m pitbridge init-csv --out inputs/scalar
.venv/bin/python -m pitbridge build --csv-dir inputs/scalar --out csv-report
.venv/bin/python -m pitbridge verify --out csv-report
```

The folder contains three CSVs and a README: 11 synthetic observations, 15
decisions and three feature rules. Edit `tax-a-v2`'s `ingested_at` in
`inputs/scalar/observations.csv` to `2026-04-03T00:00:00Z`, then build and verify
a new report. The `SME-A-4` invoice selection changes from revision 2 / 180,000
to revision 1 / 100,000. Inspect the selected source and availability time.

For a separate rolling case, use `init-csv --rolling --out inputs/rolling`, then
`aggregate --csv-dir inputs/rolling` and `verify-rolling` with a new output.
The [complete rolling commands and CSV contract](https://github.com/dev-belly/PITBridge/blob/v0.2.3/docs/CSV_INPUTS.md)
explain the ten observations, four decisions and three rules. The three SME-A
30-day sums are 1,500 / 4,300 / 6,300, with source membership in `members.csv`.

模板均为合成教学数据。CSV 报告的 `user_supplied` 表示接入方式，不证明数据真实、
完整或已被银行使用。安装后，生成、编辑、构建和独立核验可离线完成。

### CreditVintage: validate observed loans across time

The checked wheel includes 35,000 observed SBA loans, the protocol and conversion
audit. The target is recorded charge-off within 24 calendar months. No Git,
PITBridge, GPU or raw 574 MB download is needed to run and refit it.

**Windows PowerShell**

```powershell
mkdir creditvintage-sba-run
cd creditvintage-sba-run
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install "https://github.com/dev-belly/CreditVintage/releases/download/v0.8.2/creditvintage_research-0.8.2-py3-none-any.whl"
.\.venv\Scripts\python.exe -m creditvintage sba-benchmark --out report
.\.venv\Scripts\python.exe -m creditvintage verify-sba report
```

**Linux / macOS**

```bash
mkdir creditvintage-sba-run
cd creditvintage-sba-run
python3 -m venv .venv
.venv/bin/python -m pip install "https://github.com/dev-belly/CreditVintage/releases/download/v0.8.2/creditvintage_research-0.8.2-py3-none-any.whl"
.venv/bin/python -m creditvintage sba-benchmark --out report
.venv/bin/python -m creditvintage verify-sba report
```

Open `report/index.html`. Verification should report `status: verified`,
`refitted: true`, 35,000 source / 10,000 test loans and **89 recorded test events**.
All three methods share the same test loans. Logistic AUC is **0.6723**;
isotonic calibration improves Brier from **0.009011** to **0.008819** while
reducing AUC to **0.6584**. Retain both results. Review 1,000 loans to inspect
26/89 events for logistic: this does not estimate prevented losses.

训练/校准/测试分别为 2006–2010、2013、2016–2017 的真实放款队列，前一阶段
的 24 月表现期在下一阶段开始前成熟。最终快照没有历史首次发布或特征修订
记录，因此明确作为回溯放款研究；它与合成 180 天逾期和 UCI 静态目标分开。
全部预测、逐年结果、无标签队列和 300 次成对月份重采样均在下载包内。

[Full protocol and original-source reconstruction](https://github.com/dev-belly/CreditVintage/blob/main/docs/SBA_CREDIT.md) ·
[Report an actual independent run](https://github.com/dev-belly/CreditVintage/issues/new?template=sba_reproduction.yml).
Use a new output folder on repeat; preserve the exact error if a step fails.

### CreditVintage: replay SBA review budgets in SQLite

Use this route to reproduce the **observed SBA review-budget comparison** in SQL.
It differs from the installed synthetic cohort analysis in the next section.
The runner and its adjacent SQL file live in `examples/`; installing the v0.8.2
wheel alone does not create those files. You need Git and Python 3.12+.

Start in a new parent directory. Both routes select source commit
[`1ac8217a50f723c3851986e67a835415572a9882`](https://github.com/dev-belly/CreditVintage/commit/1ac8217a50f723c3851986e67a835415572a9882),
recorded as the source snapshot on 2026-11-05. The checkout includes the frozen
35,000-loan sample; no official raw-data download or PITBridge install is needed.

**Windows PowerShell**

```powershell
git clone --branch main https://github.com/dev-belly/CreditVintage.git creditvintage-sba-sql-run
cd creditvintage-sba-sql-run
git checkout --detach 1ac8217a50f723c3851986e67a835415572a9882
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -e .
.\.venv\Scripts\python.exe -m creditvintage sba-benchmark --out outputs/sba-sql
.\.venv\Scripts\python.exe -m creditvintage verify-sba outputs/sba-sql
.\.venv\Scripts\python.exe examples/sba_review_sql.py outputs/sba-sql
```

**Linux / macOS**

```bash
git clone --branch main https://github.com/dev-belly/CreditVintage.git creditvintage-sba-sql-run
cd creditvintage-sba-sql-run
git checkout --detach 1ac8217a50f723c3851986e67a835415572a9882
python3 -m venv .venv
.venv/bin/python -m pip install -e .
.venv/bin/python -m creditvintage sba-benchmark --out outputs/sba-sql
.venv/bin/python -m creditvintage verify-sba outputs/sba-sql
.venv/bin/python examples/sba_review_sql.py outputs/sba-sql
```

Installation requires network access; generation, refitting and SQL replay then
use bundled inputs offline. Run each command only after the preceding one
succeeds. Use a new evidence directory on another benchmark run; the SQL runner
can inspect the same complete evidence repeatedly without modifying it.

The final command independently refits and verifies the saved evidence again
before SQLite ranks the scores. On success, check `status: matched_saved_evidence`,
`prediction_rows: 10000`, `policy_rows: 9`, `queue_rows: 3000` and
`labels_used_for_ranking: false`. The queue count totals three methods' 1,000-row
lists, not 3,000 distinct borrowers. Explain **26/1,000** precision versus
**26/89** event capture; neither measures prevented losses.
[SQL, tie-breaking and the full exercise](https://github.com/dev-belly/CreditVintage/blob/1ac8217a50f723c3851986e67a835415572a9882/docs/SBA_REVIEW_SQL.md).

### CreditVintage: SQL analysis and a review queue

**Windows PowerShell**

```powershell
mkdir creditvintage-first-run
cd creditvintage-first-run
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install "https://github.com/dev-belly/CreditVintage/releases/download/v0.8.2/creditvintage_research-0.8.2-py3-none-any.whl"
.\.venv\Scripts\python.exe -c "from importlib.metadata import version; print(version('creditvintage-research'))"
.\.venv\Scripts\python.exe -m creditvintage.cli run --out evaluation
.\.venv\Scripts\python.exe -m creditvintage.cli verify evaluation
.\.venv\Scripts\python.exe -m creditvintage.cli analyze evaluation --out analysis
.\.venv\Scripts\python.exe -m creditvintage.cli verify-analysis analysis
```

**Linux / macOS**

```bash
mkdir creditvintage-first-run
cd creditvintage-first-run
python3 -m venv .venv
.venv/bin/python -m pip install "https://github.com/dev-belly/CreditVintage/releases/download/v0.8.2/creditvintage_research-0.8.2-py3-none-any.whl"
.venv/bin/python -c "from importlib.metadata import version; print(version('creditvintage-research'))"
.venv/bin/python -m creditvintage.cli run --out evaluation
.venv/bin/python -m creditvintage.cli verify evaluation
.venv/bin/python -m creditvintage.cli analyze evaluation --out analysis
.venv/bin/python -m creditvintage.cli verify-analysis analysis
```

Open `analysis/index.html`. The original synthetic evaluation has **480 mature
test applications**; the analysis produces **21 group rows and 48 review-queue
rows**. The queue omits future outcome labels. Different grouping views describe
the same portfolio, so their rows must not be summed together. Verification
rebuilds the analysis from its frozen source report and checks the SQL results
against independent Python counts and sums.

先解释“固定 10% 的复核名额”和每个客群风险率的分母，再沿
[业务案例](https://github.com/dev-belly/CreditVintage/blob/main/docs/BUSINESS_CASE.md)
与 [人工复核流程](https://github.com/dev-belly/CreditVintage/blob/main/docs/REVIEW_WORKFLOW.md)
展开。这些计数来自原始评估；单独的 PITBridge 联合溯源案例使用不同样本。
合成演示不能证明真实客户违约预测、业务降损或上线效果。

### CreditVintage: editable CSVs and input diagnostics

The same installed v0.8.2 package can create complete input files before you
replace them with compatible data of your own.

Use a new input directory. Version 0.8.2 prepares the whole case before publishing
it: interrupted file writes, hashing or publication leave no partial case to
block a direct retry. Existing paths are refused and preserved; parent directories
may remain. The first two commands below generate and diagnose without fitting;
the latter two run and verify the synthetic evaluation.

**Windows PowerShell**

```powershell
.\.venv\Scripts\python.exe -m creditvintage init-inputs --out inputs/example
.\.venv\Scripts\python.exe -m creditvintage check-inputs inputs/example
.\.venv\Scripts\python.exe -m creditvintage run --applications inputs/example/applications.csv --features inputs/example/features.csv --performance inputs/example/performance.csv --config inputs/example/cohorts.json --out csv-evaluation
.\.venv\Scripts\python.exe -m creditvintage verify csv-evaluation
```

**Linux / macOS**

```bash
.venv/bin/python -m creditvintage init-inputs --out inputs/example
.venv/bin/python -m creditvintage check-inputs inputs/example
.venv/bin/python -m creditvintage run --applications inputs/example/applications.csv --features inputs/example/features.csv --performance inputs/example/performance.csv --config inputs/example/cohorts.json --out csv-evaluation
.venv/bin/python -m creditvintage verify csv-evaluation
```

This smaller editable case has **480 total synthetic applications**, split
240/120/120, and verification reports **120 held-out applications**. Its
`case.json` identifies its generated origin. The earlier built-in demonstration
uses a different sample size. Input diagnostics collect file/physical-line
errors and return JSON plus exit code 2 for invalid data, without fitting or
rewriting files. Fix row errors first; blocked relationship or cohort checks
are explicitly identified. Readiness checks the documented event contract and
mature evaluation windows, not source authenticity or predictive quality.

Version 0.8.2 requires dates such as `2024-10-01` throughout the CSVs, cohort
configuration and `monitor --as-of`. Compact dates (`20241001`), ISO week dates
(`2024-W40-2`), timestamps and surrounding spaces are rejected. The checker
identifies the file, physical line and column without rewriting inputs. Reports
already generated with canonical dates remain verifiable; see the
[upgrade notes](https://github.com/dev-belly/CreditVintage/blob/main/docs/releases/v0.8.2.md).

Replace all three CSVs and edit the complete calendar for your own compatible
records. [Input contract and diagnostic output](https://github.com/dev-belly/CreditVintage/blob/main/docs/CUSTOM_INPUTS.md).

### CreditVintage: check early monitoring before training

The installed v0.8.2 package can check monitoring inputs before fitting:

**Windows PowerShell**

```powershell
.\.venv\Scripts\python.exe -m creditvintage preflight --as-of 2024-10-01
```

**Linux / macOS**

```bash
.venv/bin/python -m creditvintage preflight --as-of 2024-10-01
```

This built-in synthetic check prints JSON and writes no files. It returns
`ready_for_monitoring`, `model_fitted: false`, 960 training applications,
480 calibration applications and 320 visible current applications. Another
160 current applications are not yet visible. Historical labels must be mature;
current labels are neither required nor counted.

For your own compatible CSVs, add all three input paths and `--config` as shown
in the [monitoring-input walkthrough](https://github.com/dev-belly/CreditVintage/blob/main/docs/CUSTOM_INPUTS.md).
The smaller editable case above has 80 visible and 40 not-yet-visible current
applications at this cutoff. Omitting `--as-of` retains mature evaluation
preflight. Readiness produces no scores or PSI and does not establish numerical
fitting success or predictive quality. The actual `monitor` command follows the
same population gates and performs the scoring checks.

### CreditVintage: diagnose missing decision-time features

The v0.8.2 diagnostic keeps every expected input slot and reports coverage
before strict distribution/scoring checks can succeed.

**Windows PowerShell**

```powershell
.\.venv\Scripts\python.exe -m creditvintage monitor-feature-quality --as-of 2024-10-01 --out feature-quality
.\.venv\Scripts\python.exe -m creditvintage verify-feature-quality feature-quality
```

**Linux / macOS**

```bash
.venv/bin/python -m creditvintage monitor-feature-quality --as-of 2024-10-01 --out feature-quality
.venv/bin/python -m creditvintage verify-feature-quality feature-quality
```

Open `feature-quality/index.html`. The built-in synthetic case deliberately has
four unavailable slots: all 320 visible current applications stay in the feature
denominators, and 316 have all three inputs. Another 160 current applications
are not yet visible. Known late arrivals, post-decision observations and no
visible event are reported separately, using only records visible by the cutoff.

诊断成功生成或核验通过，仍然可以包含不完整申请。原有评分与分布检查继续拒绝
缺失的决策时特征；这里不补零、不删除这些申请，也不读取结果文件或拟合模型。
自己的数据只需两张事件表和日期配置。小月份保留计数，空人群不被显示为完整。
[Reason definitions, timing and evidence](https://github.com/dev-belly/CreditVintage/blob/main/docs/FEATURE_QUALITY.md).

Explain why the feature denominator is 320 while the complete-application count
is 316, and why an event dated after the report cutoff cannot explain an earlier gap.

### CreditVintage: check explicit coverage conditions

With the installed v0.8.2 environment, generate a diagnostic and an editable
policy. Review its conditions before applying it to your data. The example
requires at least 20 current applications and full coverage for each input.

**The check deliberately exits 3** because this synthetic case has three failed
feature rules. Keep the report and run verification separately; verification
returns 0 with `policy_status: fail`. Do not treat verification as a passed gate.

**Windows PowerShell**

```powershell
.\.venv\Scripts\python.exe -m creditvintage monitor-feature-quality --as-of 2024-10-01 --out quality-policy
.\.venv\Scripts\python.exe -m creditvintage init-feature-policy --out coverage-policy.json
.\.venv\Scripts\python.exe -m creditvintage check-feature-quality quality-policy --policy coverage-policy.json --out feature-check
.\.venv\Scripts\python.exe -m creditvintage verify-feature-check feature-check
```

**Linux / macOS**

```bash
.venv/bin/python -m creditvintage monitor-feature-quality --as-of 2024-10-01 --out quality-policy
.venv/bin/python -m creditvintage init-feature-policy --out coverage-policy.json
.venv/bin/python -m creditvintage check-feature-quality quality-policy --policy coverage-policy.json --out feature-check
.venv/bin/python -m creditvintage verify-feature-check feature-check
```

Open `feature-check/index.html`. The current feature counts are 318/320, 319/320
and 319/320: three failed rules, while four applications are incomplete. Edit
population, month, input, minimum applications and decimal-string coverage in the
policy. Empty/small groups are insufficient. Exact counts decide the condition;
rounded display rates do not.

检查退出码 0 表示所列规则全部通过；3 表示失败或证据不足，但保留完整结果；2
表示输入、证据或输出错误。宽松或部分规则通过，仍不允许原评分流程使用缺失输入。
独立保存的策略摘要可用于核验批准过的规则；它不认证源数据真假。
[Policy schema, exit codes and trusted digest](https://github.com/dev-belly/CreditVintage/blob/main/docs/FEATURE_POLICY.md) ·
[Published failed example](https://dev-belly.github.io/CreditVintage/feature-check/).

### CreditVintage: inspect input distributions without labels

The v0.8.2 wheel also compares decision-time inputs without fitting a model or
loading an outcome file, including historical outcomes.

**Windows PowerShell**

```powershell
.\.venv\Scripts\python.exe -m creditvintage monitor-features --as-of 2024-10-01 --out feature-monitor
.\.venv\Scripts\python.exe -m creditvintage verify-feature-monitor feature-monitor
```

**Linux / macOS**

```bash
.venv/bin/python -m creditvintage monitor-features --as-of 2024-10-01 --out feature-monitor
.venv/bin/python -m creditvintage verify-feature-monitor feature-monitor
```

Open `feature-monitor/index.html`. The built-in synthetic case has 480 reference
and 320 visible current applications, with another 160 current applications not
yet visible. Four numeric inputs use empirical KS distance; segment composition
uses total variation. These are descriptive marginal distances, without
significance tests, automatic thresholds or a claim of model deterioration.
Small monthly samples have no distance estimate. Use a new output directory
for each run; existing reports are not overwritten.

自己的输入只需申请表、特征事件表和完整日期配置，不需要结果表。现有严格时点规则
仍适用，缺失特征不会被补零或悄悄删除；金额以整数分保留。核验会从所保存的事件
重建快照、分布与页面，不能据此证明源数据真实。
[Two-CSV input contract and arithmetic](https://github.com/dev-belly/CreditVintage/blob/main/docs/FEATURE_MONITORING.md).

Explain why this command needs no historical labels while `monitor` does, and
why a larger distribution distance does not by itself establish worse predictions.

### CreditVintage: observed public credit

The installed CreditVintage snapshot above also includes the attributed UCI
German credit table. From that same directory and environment, run:

**Windows PowerShell**

```powershell
.\.venv\Scripts\python.exe -m creditvintage public-benchmark --out public-credit
.\.venv\Scripts\python.exe -m creditvintage verify-public public-credit
```

**Linux / macOS**

```bash
.venv/bin/python -m creditvintage public-benchmark --out public-credit
.venv/bin/python -m creditvintage verify-public public-credit
```

Open `public-credit/index.html`. It compares a constant reference, logistic
regression and isotonic calibration on 200 held-out records from a fixed
600/200/200 split. The package preserves the original UCI bytes and attribution;
verification refits the frozen models offline. Native good/bad labels and a
random split provide a different check from the synthetic dated-event pipeline.
They cannot establish decision-time availability or future-period performance.
[Protocol and retained negative calibration result](https://github.com/dev-belly/CreditVintage/blob/main/docs/PUBLIC_CREDIT.md).

For a suitable event dataset of your own, use the
[custom calendar and preflight walkthrough](https://github.com/dev-belly/CreditVintage/blob/main/docs/CUSTOM_INPUTS.md).

### CreditVintage: 30,000 card accounts and complete model replay

The same v0.8.2 environment includes the larger UCI credit-card cohort.

**Windows PowerShell**

```powershell
.\.venv\Scripts\python.exe -m creditvintage card-benchmark --out card-credit
.\.venv\Scripts\python.exe -m creditvintage verify-card card-credit
```

**Linux / macOS**

```bash
.venv/bin/python -m creditvintage card-benchmark --out card-credit
.venv/bin/python -m creditvintage verify-card card-credit
```

Open `card-credit/index.html`. The five fixed splits each contain 18,000 train,
6,000 calibration and 6,000 test records. Four methods share the same test
cohorts and review capacities; all 120,000 scores and 60 budget comparisons are
retained. Refitting checks the original table, assignments, scores, queues,
metrics, page and downloadable evidence ZIP. The package includes its source
notice and a reproducible integer conversion; no network or Excel parser is
needed for this workflow. [Protocol](https://github.com/dev-belly/CreditVintage/blob/main/docs/CARD_CREDIT.md).

These are overlapping random partitions of one historical Taiwan cohort.
Native subsequent-default labels differ from German good/bad classification
and the synthetic 180-day DPD experiment; none of these random splits proves
future-vintage performance.

### CurveShift: bend the curve, then replay your scenario

First [open the laboratory](https://dev-belly.github.io/StressAtlas/curveshift/), change a slider and click **Download this scenario**. The file records the visible four-tenor shock, frozen valuation date and exact source fingerprint. Install Python 3.11–3.13 and clone into a new directory.

**Windows PowerShell**

```powershell
git clone https://github.com/dev-belly/StressAtlas.git
cd StressAtlas
python -m venv .venv-curve
.\.venv-curve\Scripts\python.exe -m pip install .\labs\curveshift
.\.venv-curve\Scripts\curveshift.exe report --out output\curve
.\.venv-curve\Scripts\curveshift.exe verify output\curve
```

**Linux / macOS**

```bash
git clone https://github.com/dev-belly/StressAtlas.git
cd StressAtlas
python3 -m venv .venv-curve
.venv-curve/bin/python -m pip install ./labs/curveshift
.venv-curve/bin/curveshift report --out output/curve
.venv-curve/bin/curveshift verify output/curve
```

Open `output/curve/index.html`. After installation the report runs offline. To replay the browser download, use the installed environment's `curveshift replay` command with its actual saved path and a new result filename:

```bash
curveshift replay curveshift-scenario-2025-12-31.json --out scenario-result.json
```

For example, on Windows prefix that command with `.\.venv-curve\Scripts\`; on Linux/macOS use `.venv-curve/bin/`. Unknown fields, a different source hash or shifts outside ±300bp fail explicitly. The CLI preserves existing destinations.

Try explaining why the long-10Y/short-2Y example has approximately zero parallel DV01 but loses $93,918.70 under the documented twist. Distinguish that hedge from the separate long-only ladder used by the sliders. [Source, method and upstream attribution](https://github.com/dev-belly/StressAtlas/blob/main/labs/curveshift/README.md).

### CurveShift: solve a hedge under face and cost limits

Open the [hedge laboratory](https://dev-belly.github.io/StressAtlas/curveshift/hedge/).
Choose $0m, $2m, $4m, $6m or $8m gross hedge face, inspect the signed trades and
2025 scenario ES, then try a twist. **Download selected trades** exports the
currently selected positions; the research downloads retain every budget and
held-out loss. These are fixed-cash-flow scenarios with a 2024-12-31 pricing
date; the 2025 curves do not refit the hedge.

Using the same installed environment as above, Windows PowerShell:

```powershell
.\.venv-curve\Scripts\curveshift.exe hedge --budget-usd 6000000 --cost-bp 2
.\.venv-curve\Scripts\curveshift.exe hedge-report --out output\hedge
.\.venv-curve\Scripts\curveshift.exe hedge-verify output\hedge
```

Linux / macOS:

```bash
.venv-curve/bin/curveshift hedge --budget-usd 6000000 --cost-bp 2
.venv-curve/bin/curveshift hedge-report --out output/hedge
.venv-curve/bin/curveshift hedge-verify output/hedge
```

Open `output/hedge/index.html`. The source-bound API also offers `POST /hedge`.
[Formulation, assumptions and independent checks](https://github.com/dev-belly/StressAtlas/blob/main/labs/curveshift/docs/HEDGING.zh-CN.md).

### StressAtlas: replay with less driver memory

Use Python 3.11+ and current source; the earlier v0.1.0 release predates the
streaming option. Install the pinned numerical stack before the package.

**Linux / macOS**, from an empty working directory:

```bash
git clone https://github.com/dev-belly/StressAtlas.git
cd StressAtlas
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements-replay.txt
.venv/bin/python -m pip install .
.venv/bin/python -m stressatlas demo --driver-mode stream --out outputs-stream
.venv/bin/python -m stressatlas verify --out outputs-stream
.venv/bin/python scripts/benchmark_driver_modes.py --paths 50000 --obligors 400 --sectors 4
```

**Windows PowerShell**, also from an empty working directory:

```powershell
git clone https://github.com/dev-belly/StressAtlas.git
cd StressAtlas
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements-replay.txt
.\.venv\Scripts\python.exe -m pip install .
.\.venv\Scripts\python.exe -m stressatlas demo --driver-mode stream --out outputs-stream
.\.venv\Scripts\python.exe -m stressatlas verify --out outputs-stream
.\.venv\Scripts\python.exe scripts/benchmark_driver_modes.py --paths 50000 --obligors 400 --sectors 4
```

Open `outputs-stream/report.html`. Verification deliberately uses the default
memory mode to check the streamed report against the other execution route.
For a larger run, add `--driver-mode stream` to verification as well. All five
commands support the option, including `precision` and `verify-precision`.

The benchmark runs each mode in a fresh process and rejects differing report
digests. The local 352.207 → 139.750 MiB peak RSS comparison uses its 50,000-path,
400-obligor, four-sector, three-scenario synthetic fixture; it is separate from
the report's default 160 loans / 80 obligors / 20,000 paths / five scenarios.
Streaming trades extra random-number generation for less retained driver memory.
Full losses, sector paths and bootstrap statistics remain in memory. Windows
generates and verifies its own bundle; the saved Linux fingerprint need not
match another numerical build. [Method and measurements](https://github.com/dev-belly/StressAtlas/blob/main/docs/METHODOLOGY.md#driver-memory-and-streaming).

### Reconcile profit to operating cash

Replay the completed [profit-to-CFO research](https://dev-belly.github.io/StatementTrace/cashflow/profit-bridge/).
From an empty working directory, Linux / macOS:

```bash
git clone https://github.com/dev-belly/StatementTrace.git
cd StatementTrace
python -m venv .venv
.venv/bin/python -m pip install .
.venv/bin/python -m statementtrace profit-bridge --out output/profit-bridge
.venv/bin/python -m statementtrace verify-profit-bridge output/profit-bridge
```

Windows PowerShell, also from an empty working directory:

```powershell
git clone https://github.com/dev-belly/StatementTrace.git
cd StatementTrace
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install .
.\.venv\Scripts\python.exe -m statementtrace profit-bridge --out output/profit-bridge
.\.venv\Scripts\python.exe -m statementtrace verify-profit-bridge output/profit-bridge
```

The default report is Chinese; use `--language en` for English. Expect six
issuer-years and 144 exact Python/SQLite checks. Saved sources include 116
selected values and eight explicitly unextracted amounts. Rounded tax cash
payments retain their reported precision; missing acquisition and finance-lease
details are never converted to zero. `--as-of 2025-02-04` redacts Alphabet's
comparative figures under this packet's filed-date convention.

### Verify a session-split model comparison

[AlphaForge's refitted experiment](https://dev-belly.github.io/alphaforge/experiments/real-sp500-session-v2/)
compares five methods under one forecast coverage, three predefined model seeds
and two cost assumptions. Inspect the six training-label boundaries in the
[Chinese brief](https://dev-belly.github.io/alphaforge/research-comparison.zh-CN/).

From an empty working directory, **Linux / macOS**:

```bash
git clone https://github.com/dev-belly/alphaforge.git
cd alphaforge
python -m venv .venv
.venv/bin/python -m pip install .
.venv/bin/python scripts/verify_comparison.py docs/experiments/real-sp500-session-v2
```

**Windows PowerShell**:

```powershell
git clone https://github.com/dev-belly/alphaforge.git
cd alphaforge
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install .
.\.venv\Scripts\python.exe scripts/verify_comparison.py docs/experiments/real-sp500-session-v2
```

Installation uses the network. Verification then reads the saved bundle without
downloading raw market data or fitting models: expect 22 cases, six audited folds
and 1,217 return dates per case. It reconstructs the date masks and denominators,
and recomputes financial headlines from daily returns. Hashes identify files;
they do not certify historical source quality. Full refitting uses CPython 3.12
and the separate recorded research constraints in the linked brief.

### If a step fails

Check that Python satisfies the required version and that installation finished
before running the next command. Confirm that you used the named environment's
Python and a new output directory. For feedback, include the source commit,
operating system, Python version, exact command and full error message:
[PITBridge trial](https://github.com/dev-belly/PITBridge/issues/new?template=trial_feedback.md) ·
[CreditVintage trial](https://github.com/dev-belly/CreditVintage/issues/new?template=trial_feedback.yml).
Use synthetic inputs in public reports.

## Review the work

| Role / question | Inspect a result | Follow the implementation | Ask about the limit |
| :--- | :--- | :--- | :--- |
| Public credit modeling: what does a learned score add? | [Five-split comparison](https://dev-belly.github.io/CreditVintage/public-credit-comparison/) | [Training and saved-score verification](https://github.com/dev-belly/CreditVintage/blob/main/examples/german_credit.py) | Why does static good/bad classification not establish future-vintage performance? |
| Credit / SQL analysis: which cohorts need attention? | [Cohort analysis](https://dev-belly.github.io/CreditVintage/analysis/) | [Executed SQL](https://github.com/dev-belly/CreditVintage/blob/main/src/creditvintage/business_groups.sql) | Why is 25/48 review precision different from 25/107 event capture? |
| Financial data engineering: what could a past decision know? | [Source-to-prediction explorer](https://dev-belly.github.io/CreditVintage/lineage/) | [PITBridge selection engine](https://github.com/dev-belly/PITBridge/blob/main/src/pitbridge/core.py) | Why must publication and ingestion both precede the decision? |
| Portfolio risk: how stable is a tail estimate? | [Stress precision report](https://dev-belly.github.io/StressAtlas/precision/) | [Precision method](https://github.com/dev-belly/StressAtlas/blob/main/docs/PRECISION.md) | Which uncertainty is measured, and which PD/LGD assumptions remain unvalidated? |

Each result links its inputs, method, validation and limitations.

[Project directory](CATALOG.md) · [Project overview](FOR_RECRUITERS.md) · [Validation archive](PROJECT_REVIEW.md)
