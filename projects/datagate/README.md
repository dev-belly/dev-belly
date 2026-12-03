# DataGate · 财务批次数据契约

DataGate validates CSV batches with a versioned TOML contract and emits a deterministic JSON report for CI. It uses the Python standard library.

在财务流水入库前检查列结构、类型、主键冲突与批次行数变化。报告记录输入哈希、规则、受影响记录数和示例行号，方便按同一口径重跑。

## 运行样例

准备 Python 3.11 或更高版本，在本项目目录执行。

~~~shell
python -m datagate --contract examples/settlements.toml --baseline examples/baseline.csv examples/candidate.csv
python -m datagate --contract examples/settlements.toml --baseline examples/baseline.csv --report report.json examples/rejected.csv
~~~

通过样例有 9 行，较 8 行基线变化 12.50%，低于 25% 的上限。拒绝样例有 6 项检查失败，包括重复主键、无效日期、金额精度错误、越界金额、不允许的币种和字段缺失。`report.json` 中的 `sample_lines` 指向 CSV 记录开始的物理行。

| 退出码 | 含义 |
| --- | --- |
| `0` | 候选批次通过 |
| `1` | 候选数据违反契约或超出允许的行数变化 |
| `2` | 契约、基线、参数或文件访问失败 |

## 契约口径

- 支持 `text`、`date` 和 `amount`。日期为有效的 `YYYY-MM-DD`，金额使用两位小数并按整数分比较上下限。
- 表头按名称匹配，列顺序可变。主键可由多个必填列组成。`required = false` 允许对应单元格为空。
- 配置 `max_row_change_percent` 时需提供合格的基线 CSV。候选与基线通过行检查后，按 `|候选行数 − 基线行数| / 基线行数` 核对阈值，等于阈值时放行。
- 支持 UTF-8 和 UTF-8 BOM。CSV 上限 16 MiB，主键保存在内存中。报告每条规则最多列出五个样例行号，内容保留原始输入的 SHA-256。

指定 `--report` 时通过同目录临时文件原子替换 JSON。用于 CI 时可把退出码作为导入条件。使用旧批次作为基线时，由调用方选定已接受的批次。

~~~shell
python -m unittest discover -s tests -v
~~~

[示例契约](examples/settlements.toml) · [校验实现](datagate/checks.py) · [命令行测试](tests/test_cli.py)
