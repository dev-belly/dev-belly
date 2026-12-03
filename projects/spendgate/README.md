# SpendGate · 部门预算审批台

SpendGate is a Java and PostgreSQL spending workbench covering submission, approval, withdrawal, month-end reconciliation and CSV review.

用 **Java 21、Spring Boot、Spring Security、PostgreSQL 和原生 JavaScript** 跑通部门支出的月末流程。申请始终归到提交时的预算期。审批人可按月查账、导出明细并在核对通过后结账。

![研发部 12 月结账后的预算、申请与处理记录](docs/month-end.png)

## 在本机运行

准备 JDK 21、Maven 3.9 和 Docker Compose。在本项目目录打开 PowerShell。

~~~powershell
docker compose up -d --wait
$env:SPENDGATE_DEMO_PASSWORD = "spendgate-local"
mvn "-DskipTests" package
java -jar target/spendgate-0.1.0.jar
~~~

浏览器打开 [本地预算审批台](http://127.0.0.1:8080/)。默认使用 2026 年 12 月的合成预算与申请。四个本地演示账号共享启动时设置的演示密码。

| 部门 | 申请人 | 审批人 |
| --- | --- | --- |
| 研发部 | `lin` 林宇 | `mei` 梅青 |
| 运营部 | `rui` 宋睿 | `wen` 方文 |

## 复现一次月末核对

从新建的演示数据库开始，研发部的 12 月预算上限为 ¥30,000.00，已有一笔 ¥6,400.00 的批准记录。

1. 以 `lin` 登录，提交一笔 ¥1,234.56 的申请。在既有的「设计工具团队席位」里填说明并撤回。
2. 以 `mei` 登录，批准新申请，再驳回「接口联调测试设备」。研发部已批准金额应为 ¥7,634.56，可用额度为 ¥22,365.44。
3. 核对一致且没有待审批申请后，填写说明提交结账。导出的 12 月 CSV 应有五条申请，其中两条已批准、两条已驳回、一条已撤回。
4. 开启 2027 年 1 月并设置 ¥20,000.00 上限。切回 12 月并重新导出。两份 12 月 CSV 的内容一致。

| 操作 | 可执行账号 | 对预算的影响 |
| --- | --- | --- |
| 提交 | 申请人 | 记录待审批申请与事件 |
| 批准 | 本部门审批人 | 在同一事务内扣减预算、写入审批金额和事件 |
| 驳回 | 本部门审批人 | 记录驳回意见与事件 |
| 撤回 | 原申请人 | 结束待审批申请并记录撤回原因 |
| 结账、开启下月 | 本部门审批人 | 核对当月账面和事件，保存结账时间、人员和说明 |

用 DataGate 可独立核对导出文件里的五条明细与 ¥7,634.56 的已批准总额。[跨项目复现步骤](../datagate/README.md#复核-spendgate-导出)

## 接口与事务

| 接口 | 行为 |
| --- | --- |
| `GET /api/desk` | 当前角色、部门预算、状态计数、分页和 CSRF 令牌。支持 `period=YYYY-MM`、`status`、`page` 和 `size`。 |
| `GET /api/requests/{id}` | 一条可见申请和按写入顺序排列的事件 |
| `POST /api/requests` | 接收 `submissionKey`、`title`、`amount`、`note` 和可选的 `period`。相同提交编号和内容重试返回原申请。 |
| `POST /api/requests/{id}/decision` | 接收 `outcome`（`APPROVED` 或 `REJECTED`）和 `note`。已处理或余额不足返回 409。 |
| `POST /api/requests/{id}/withdraw` | 申请人通过 `note` 撤回本人的待审批申请。 |
| `GET /api/periods/{period}/report` | 查看账面扣减、申请已批金额、审批事件金额及逐笔差异数。 |
| `GET /api/periods/{period}/export.csv` | 下载该部门对应月份的 UTF-8 CSV。金额是两位小数字符串，导出覆盖整月。 |
| `POST /api/periods/{period}/close` | 接收 `note`，检查待审批数和核对结果后结账。 |
| `POST /api/periods` | 接收 `period` 和 `limit`，在上一期结账后开启相邻的下一个月。 |

金额入库用整数分。预算期的复合键把部门与月份绑定，部分唯一索引约束每个部门最多一个开放月份。审批和撤回先锁预算期，再锁申请。批准时带余额条件的 `UPDATE`、状态变更及带金额的审批事件在同一事务内提交。

结账持有同一把预算期行锁，直到确认待审批数为零、已批准申请金额等于账面扣减和审批事件金额，且逐笔事件与申请状态一致。报表和导出使用 PostgreSQL 的可重复读事务，在同一个快照内核对并读取明细。Flyway V3 将原有申请归到原预算期，为已有批准记录回填事件金额。

同一个审批人用相同参数重试结账或开账时，返回已经保存的结果。首次开账返回 201，重试返回 200，修改预算上限或结账说明的重试返回 409。

登录通过会话 Cookie 保持，写请求提交 `GET /api/desk` 返回的 CSRF 请求头。服务默认绑定本机，账号和初始预算为演示配置。需要使用已有 PostgreSQL 时，可通过 `SPENDGATE_DB_URL`、`SPENDGATE_DB_USER` 和 `SPENDGATE_DB_PASSWORD` 指定连接，Flyway 负责建表和迁移。

## 验证

先启动 Compose 数据库，并一次性创建测试数据库。集成测试在独立临时 schema 中覆盖认证与隔离、重复提交、精确金额、两笔并发审批、同一申请的批准与撤回竞争、分页、月末结账和 V2 数据升级。

~~~powershell
docker compose exec -T db psql -U spendgate -d postgres -c "CREATE DATABASE spendgate_test"
mvn verify
~~~

测试连接可用 `SPENDGATE_TEST_DB_URL`、`SPENDGATE_TEST_DB_USER` 和 `SPENDGATE_TEST_DB_PASSWORD` 覆盖。

GitHub Actions 还会用 Chromium 跑一遍实际工作台，覆盖刷新、审批返回额度冲突、写入成功后读取失败、切换月份和窄屏布局。浏览器导出的 CSV 会进入 DataGate 做分组核对并复验 ZIP。

[审批与预算事务](src/main/java/io/github/devbelly/spendgate/DeskService.java) · [月度结账与导出](src/main/java/io/github/devbelly/spendgate/BudgetPeriods.java) · [数据库迁移](src/main/resources/db/migration/V3__monthly_budget_periods.sql) · [集成测试](src/test/java/io/github/devbelly/spendgate/DeskIntegrationTest.java)
