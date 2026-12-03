# DataGate · 财务批次数据契约

DataGate validates CSV batches against versioned TOML contracts and independent control totals. Accepted releases can be replayed from an offline ZIP using the Python standard library.

在财务流水入库前检查列结构、类型、主键、批次行数和分币种金额。报告记录输入哈希、失败规则、示例行号和金额差额。合格批次可生成带原始输入的 ZIP，供下游重跑核验。

## 运行样例

准备 Python 3.11 或更高版本，在本项目目录执行。

~~~shell
python -m datagate --contract examples/settlements.toml --baseline examples/baseline.csv examples/candidate.csv
python -m datagate --contract examples/settlements.toml --baseline examples/baseline.csv --report report.json examples/rejected.csv
~~~

通过样例有 9 行，较 8 行基线变化 12.50%，低于 25% 的上限。拒绝样例有 6 项检查失败，包括重复主键、无效日期、金额精度错误、越界金额、不允许的币种和字段数错误。`sample_lines` 指向 CSV 记录开始的物理行。

## 对账并生成交付包

~~~shell
python -m datagate --contract examples/reconciled-settlements.toml --baseline examples/baseline.csv --control examples/control.json --release settlements.zip examples/candidate.csv
python -m datagate verify settlements.zip
python -m datagate --contract examples/reconciled-settlements.toml --baseline examples/baseline.csv --control examples/control-hkd-mismatch.json --release blocked.zip examples/candidate.csv
~~~

| 分组 | 候选行数 | 候选金额 | 匹配控制金额 | 失败样例控制金额 | 失败差额 |
| --- | ---: | ---: | ---: | ---: | ---: |
| CNY | 5 | 474.19 | 474.19 | 474.19 | 0.00 |
| HKD | 4 | 817.40 | 817.40 | 822.40 | −5.00 |

控制文件由调用方提供，记录候选原文件的 SHA-256 和分组总额。对账取候选金额减控制金额，各组金额按原文件符号精确汇总。失败样例的列、类型、主键和行数都通过，港币金额差异使整个批次退出 1。

发布的 ZIP 包含候选 CSV、契约、报告和该次使用的基线与控制文件。`verify` 读取包内原始输入、重算验收报告，再逐字节比对报告。对同一份输入重复发布会得到相同的 ZIP，同名不同内容的交付包会触发路径冲突。

同时指定 `--release` 和 `--report` 时，合格批次在 ZIP 成功发布后才提交 JSON 报告。两份产物里的报告内容一致。交付路径冲突时保留原有报告与 ZIP。

## 复核 SpendGate 导出

执行 SpendGate 的月末演示，下载研发部 12 月 CSV。在控制文件中填写 `dataset` 为 `spendgate_monthly`，`candidate_sha256` 为下载文件的 SHA-256，以及 `totals` 中唯一的分组 `Engineering`。该演示独立核对的预期值为 5 条申请、已批金额 `7634.56`。控制文件结构与商户结算样例一致。[SpendGate 演示步骤](../spendgate/README.md#复现一次月末核对) · [控制文件样例](examples/control.json)

该契约逐条核对申请状态和金额。批准记录的已批金额必须等于申请金额，其余状态的已批金额必须为零。分组总额一致时，单笔金额差异也会报告到对应 CSV 行。标题作为自由文本保留原始空格，流水编号和状态仍使用严格的文本规则。

零申请的月份会导出只有表头的 CSV。这时控制文件使用该 CSV 的哈希和空数组 `"totals": []`。如果实际文件出现记录，空控制总表会触发对账失败。

~~~shell
python -m datagate --contract examples/spendgate-export.toml --control control-spendgate.json --release spendgate-december.zip spendgate-engineering-2026-12.csv
python -m datagate verify spendgate-december.zip
~~~

## 退出码与边界

| 退出码 | 含义 |
| --- | --- |
| `0` | 候选批次通过 |
| `1` | 候选数据违反契约、行数变化超出阈值、金额对账失败，或交付包复验失败 |
| `2` | 契约、基线、控制文件格式、参数或文件访问失败 |

## 契约口径

- 支持 `text`、`date` 和 `amount`。日期为有效的 `YYYY-MM-DD`，金额使用两位小数并按整数分比较上下限。
- 表头按名称匹配，列顺序可变。主键可由多个必填列组成。`required = false` 允许对应单元格为空。
- 配置 `max_row_change_percent` 时需提供合格的基线 CSV。候选与基线通过行检查后，按 `|候选行数 − 基线行数| / 基线行数` 核对阈值，等于阈值时放行。
- `min_rows` 默认为 1。显式设为 0 时允许只有表头的批次。空基线和空候选的变化率为 `0.00`。从空基线变成非空批次时，变化率无法定义，报告记为 `null` 并拒绝该批次。
- 配置 `reconcile` 时需要控制文件。分组列使用带允许值的必填文本字段，汇总列使用必填金额字段。
- 支持 UTF-8 和 UTF-8 BOM。CSV 上限 16 MiB，主键保存在内存中。报告每条规则最多列出五个样例行号，内容保留原始输入的 SHA-256。

指定 `--report` 时通过同目录临时文件原子替换 JSON。发布包也先在同目录生成，再通过原子链接交付，需要目标文件系统支持硬链接。CI 可以用退出码控制后续导入。基线由调用方选取已接受的批次。

~~~shell
python -m unittest discover -s tests -v
~~~

[契约样例](examples/reconciled-settlements.toml) · [金额核对](datagate/reconcile.py) · [交付包复验](datagate/bundle.py) · [场景测试](tests/test_release.py)
