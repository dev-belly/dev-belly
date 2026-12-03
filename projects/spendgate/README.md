# SpendGate · 部门预算审批台

SpendGate is a local Java web application for submitting and approving department spending. PostgreSQL enforces the budget under concurrent approvals and records who handled each request.

用 **Java 21、Spring Boot、Spring Security、PostgreSQL 和原生 JavaScript** 跑通提交、审批和预算扣减。登录后，申请人能够提交和查看自己的申请，审批人能够处理本部门申请，双方都能沿着时间线追踪结果。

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

用 `lin` 提交一笔 ¥1,234.56 的申请，再以 `mei` 登录，填审批意见并批准。研发部的可用额度减少 ¥1,234.56，申请详情新增审批事件。刷新或重启后可继续查看原记录。

## 接口与事务

| 接口 | 行为 |
| --- | --- |
| `GET /api/desk` | 当前角色、部门预算、状态计数、最近 100 条可见申请和 CSRF 令牌 |
| `GET /api/requests/{id}` | 一条可见申请和按写入顺序排列的事件 |
| `POST /api/requests` | 接收 `submissionKey`、`title`、`amount` 和 `note`。相同内容重试返回同一申请，用同一个编号改内容返回 409。 |
| `POST /api/requests/{id}/decision` | 接收 `outcome`（`APPROVED` 或 `REJECTED`）和 `note`。已处理或余额不足返回 409。 |

金额用整数分入库。申请行锁保证同一申请只决策一次，预算扣减使用带余额条件的 `UPDATE`，把核对与扣减交给同一条 SQL。预算、状态和事件在同一事务中提交。部门超出额度时，申请仍保留待审批状态。

登录通过会话 Cookie 保持，写请求提交 `GET /api/desk` 返回的 CSRF 请求头。服务默认绑定本机，账号及单月预算为演示配置。需要使用已有 PostgreSQL 时，可通过 `SPENDGATE_DB_URL`、`SPENDGATE_DB_USER` 和 `SPENDGATE_DB_PASSWORD` 指定连接，Flyway 负责初始化。

## 验证

先启动 Compose 数据库，并一次性创建测试数据库。集成测试在独立临时 schema 中验证认证、角色隔离、幂等、整数金额和两类并发审批。

~~~powershell
docker compose exec -T db psql -U spendgate -d postgres -c "CREATE DATABASE spendgate_test"
mvn verify
~~~

测试连接可用 `SPENDGATE_TEST_DB_URL`、`SPENDGATE_TEST_DB_USER` 和 `SPENDGATE_TEST_DB_PASSWORD` 覆盖。

[审批与预算事务](src/main/java/io/github/devbelly/spendgate/DeskService.java) · [数据库迁移](src/main/resources/db/migration/V1__budget_and_requests.sql) · [集成测试](src/test/java/io/github/devbelly/spendgate/DeskIntegrationTest.java)
