package io.github.devbelly.spendgate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = "spendgate.demo.password=spendgate-test")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DeskIntegrationTest {
    private static final String SCHEMA = "test_" + UUID.randomUUID().toString().replace("-", "");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;

    @DynamicPropertySource
    static void testDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv().getOrDefault("SPENDGATE_TEST_DB_URL",
                "jdbc:postgresql://127.0.0.1:5432/spendgate_test"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("SPENDGATE_TEST_DB_USER", "spendgate"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("SPENDGATE_TEST_DB_PASSWORD", "spendgate"));
        registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @BeforeEach
    void resetScenario() {
        db.execute("TRUNCATE request_event, spend_request");
        db.update("DELETE FROM department_budget WHERE period_start <> DATE '2026-12-01'");
        db.update("""
                UPDATE department_budget SET limit_cents = 10000, spent_cents = 0, closed_at = NULL, closed_by = NULL,
                    close_note = NULL
                """);
    }

    @AfterAll
    void dropTestSchema() {
        db.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
    }

    @Test
    void requiresAuthenticationAndAcceptsDemoLogin() throws Exception {
        mvc.perform(get("/api/desk")).andExpect(status().isUnauthorized());
        mvc.perform(formLogin().user("lin").password("wrong-password"))
                .andExpect(redirectedUrl("/login?error"));
        mvc.perform(formLogin().user("lin").password("spendgate-test"))
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void retriesTheSameSubmissionWithoutAddingAnEvent() throws Exception {
        UUID key = UUID.randomUUID();
        String id = responseId(submit("lin", key, "12.30").andExpect(status().isCreated()));
        assertThat(responseId(submit("lin", key, "012.3").andExpect(status().isOk()))).isEqualTo(id);
        submit("lin", key, "12.31").andExpect(status().isConflict());
        assertThat(events(id)).isEqualTo(1);
        mvc.perform(get("/api/requests/{id}", id).with(user("lin")))
                .andExpect(jsonPath("$.request.cents").value(1230));
    }

    @Test
    void scopesReadsAndDecisionsToTheUserAndDepartment() throws Exception {
        String id = create("20");
        mvc.perform(get("/api/desk").with(user("wen")))
                .andExpect(jsonPath("$.overview.requests").isEmpty());
        mvc.perform(get("/api/requests/{id}", id).with(user("rui")))
                .andExpect(status().isNotFound());
        decision("wen", id, "APPROVED").andExpect(status().isNotFound());
        decision("lin", id, "APPROVED").andExpect(status().isForbidden());
        submit("mei", UUID.randomUUID(), "1").andExpect(status().isForbidden());
        assertThat(spent()).isZero();
        assertThat(events(id)).isEqualTo(1);
    }

    @Test
    void rejectsInvalidMoneyEnumAndMissingCsrf() throws Exception {
        submit("lin", UUID.randomUUID(), "0").andExpect(status().isBadRequest());
        submit("lin", UUID.randomUUID(), "1.001").andExpect(status().isBadRequest());
        String id = create("10");
        mvc.perform(asJson(post("/api/requests/{id}/decision", id).with(user("mei")).with(csrf()),
                        Map.of("outcome", 0, "note", "Checked")))
                .andExpect(status().isBadRequest());
        mvc.perform(asJson(post("/api/requests/{id}/decision", id).with(user("mei")),
                        Map.of("outcome", "APPROVED", "note", "Checked")))
                .andExpect(status().isForbidden());
        assertThat(spent()).isZero();
    }

    @Test
    void approvalCanUseTheExactBalanceAndRejectionChargesNothing() throws Exception {
        String rejected = create("50");
        decision("mei", rejected, "REJECTED").andExpect(status().isOk())
                .andExpect(jsonPath("$.events[1].kind").value("REJECTED"));
        assertThat(spent()).isZero();
        String accepted = create("100.00");
        decision("mei", accepted, "APPROVED").andExpect(status().isOk())
                .andExpect(jsonPath("$.events[1].actor").value("梅青"));
        assertThat(spent()).isEqualTo(10000);
        String insufficient = create("0.01");
        decision("mei", insufficient, "APPROVED").andExpect(status().isConflict());
        assertThat(events(insufficient)).isEqualTo(1);
        mvc.perform(get("/api/requests/{id}", insufficient).with(user("lin")))
                .andExpect(jsonPath("$.request.status").value("PENDING"));
    }

    @Test
    void twoConcurrentRequestsCannotOverspendTheDepartment() throws Exception {
        String first = create("70.00");
        String second = create("70.00");
        assertOneApproval(first, second);
        assertThat(spent()).isEqualTo(7000);
        assertThat(events(first) + events(second)).isEqualTo(3);
        mvc.perform(get("/api/desk").with(user("mei")))
                .andExpect(jsonPath("$.overview.counts.approved").value(1))
                .andExpect(jsonPath("$.overview.counts.pending").value(1));
    }

    @Test
    void twoDecisionsForOneRequestChargeOnce() throws Exception {
        String id = create("17.19");
        assertOneApproval(id, id);
        assertThat(spent()).isEqualTo(1719);
        assertThat(events(id)).isEqualTo(2);
    }

    @Test
    void closesAnAuditedPeriodAndKeepsItsExportStableAfterNextMonth() throws Exception {
        UUID key = UUID.randomUUID();
        String id = responseId(submit("lin", key, "42.15").andExpect(status().isCreated()));
        decision("mei", id, "APPROVED").andExpect(status().isOk())
                .andExpect(jsonPath("$.events[1].approvedCents").value(4215));
        close("mei", "2026-12").andExpect(status().isOk())
                .andExpect(jsonPath("$.closedBy").value("mei"));
        String original = export("2026-12");
        assertThat(original).startsWith("\uFEFFperiod,department,request_id");
        assertThat(original).contains(id, "\"42.15\",\"42.15\"");

        open("mei", "2027-02").andExpect(status().isConflict());
        open("mei", "2027-01").andExpect(status().isCreated());
        open("mei", "2027-01").andExpect(status().isOk());
        mvc.perform(get("/api/desk").with(user("mei")))
                .andExpect(jsonPath("$.overview.budget.periodStart").value("2027-01-01"))
                .andExpect(jsonPath("$.overview.requests").isEmpty());
        mvc.perform(get("/api/desk?period=2026-12").with(user("mei")))
                .andExpect(jsonPath("$.overview.counts.approved").value(1))
                .andExpect(jsonPath("$.overview.reconciliation.eventCents").value(4215));

        assertThat(responseId(submit("lin", key, "42.15").andExpect(status().isOk()))).isEqualTo(id);
        submitInPeriod("lin", key, "42.15", "2027-01").andExpect(status().isConflict());
        submitInPeriod("lin", UUID.randomUUID(), "2.00", "2026-12").andExpect(status().isConflict());
        String next = responseId(submitInPeriod("lin", UUID.randomUUID(), "7.19", "2027-01")
                .andExpect(status().isCreated()));
        decision("mei", next, "APPROVED").andExpect(status().isOk());
        assertThat(export("2026-12")).isEqualTo(original);
        assertThat(export("2027-01")).contains(next, "\"7.19\",\"7.19\"").doesNotContain(id);
    }

    @Test
    void preventsClosingWithPendingOrUnreconciledRecords() throws Exception {
        String id = create("22.00");
        open("mei", "2027-01").andExpect(status().isConflict());
        close("mei", "2026-12").andExpect(status().isConflict());
        decision("mei", id, "APPROVED").andExpect(status().isOk());
        db.update("UPDATE request_event SET approved_cents = 2100 WHERE kind = 'APPROVED'");
        mvc.perform(get("/api/periods/2026-12/report").with(user("mei")))
                .andExpect(jsonPath("$.totals.approvedCents").value(2200))
                .andExpect(jsonPath("$.totals.recordedCents").value(2200))
                .andExpect(jsonPath("$.totals.eventCents").value(2100))
                .andExpect(jsonPath("$.totals.eventMismatches").value(1))
                .andExpect(jsonPath("$.totals.balanced").value(false));
        close("mei", "2026-12").andExpect(status().isConflict());
        mvc.perform(get("/api/periods/2026-12/export.csv").with(user("mei"))).andExpect(status().isConflict());
    }

    @Test
    void sameMonthOperationCanBeRetriedAfterItsResponseIsLost() throws Exception {
        var closed = mapper.readTree(close("mei", "2026-12").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        close("mei", "2026-12").andExpect(status().isOk())
                .andExpect(jsonPath("$.closedAt").value(closed.get("closedAt").asText()));
        mvc.perform(asJson(post("/api/periods/2026-12/close").with(user("mei")).with(csrf()),
                        Map.of("note", "修改结账说明")))
                .andExpect(status().isConflict());

        var opened = mapper.readTree(open("mei", "2027-01").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsByteArray());
        open("mei", "2027-01").andExpect(status().isOk())
                .andExpect(jsonPath("$.openedAt").value(opened.get("openedAt").asText()));
        mvc.perform(asJson(post("/api/periods").with(user("mei")).with(csrf()),
                        Map.of("period", "2027-01", "limit", "3000.01")))
                .andExpect(status().isConflict());
    }

    @Test
    void concurrentIdenticalOpenOperationsCreateOnlyOnePeriod() throws Exception {
        close("mei", "2026-12").andExpect(status().isOk());
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return open("mei", "2027-01").andReturn().getResponse().getStatus();
            });
            var second = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return open("mei", "2027-01").andReturn().getResponse().getStatus();
            });
            assertThat(new int[]{first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(201, 200);
            assertThat(db.queryForObject("""
                    SELECT count(*) FROM department_budget
                    WHERE department = 'Engineering' AND period_start = DATE '2027-01-01'
                    """, Long.class)).isEqualTo(1);
        }
    }

    @Test
    void retryChecksForItsExistingSubmissionEvenWhileTheBudgetCloses() throws Exception {
        UUID id = UUID.randomUUID();
        UUID retryKey = UUID.randomUUID();
        try (var worker = Executors.newSingleThreadExecutor(); var writer = db.getDataSource().getConnection()) {
            writer.setAutoCommit(false);
            try (var update = writer.createStatement()) {
                update.executeUpdate("""
                        UPDATE department_budget SET closed_at = clock_timestamp(), closed_by = 'mei', close_note = '已核对'
                        WHERE department = 'Engineering' AND period_start = DATE '2026-12-01'
                        """);
            }
            try (var entry = writer.prepareStatement("""
                    INSERT INTO spend_request (id, submission_key, requester, department, period_start, title, note, cents, status)
                    VALUES (?, ?, 'lin', 'Engineering', DATE '2026-12-01', '测试申请', '核对经费', 1230, 'REJECTED')
                    """);
                 var event = writer.prepareStatement("""
                    INSERT INTO request_event (request_id, actor, kind, note)
                    VALUES (?, 'lin', 'SUBMITTED', ''), (?, 'mei', 'REJECTED', '已处理')
                    """)) {
                entry.setObject(1, id);
                entry.setObject(2, retryKey);
                entry.executeUpdate();
                event.setObject(1, id);
                event.setObject(2, id);
                event.executeUpdate();
            }
            var retry = worker.submit(() -> submit("lin", retryKey, "12.30"));
            try {
                boolean busy = false;
                for (int elapsed = 0; elapsed < 100 && !busy; elapsed++) {
                    busy = Boolean.TRUE.equals(db.queryForObject("""
                            SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                                WHERE datname = current_database() AND wait_event_type = 'Lock'
                                AND query LIKE '%closed_at IS NULL FOR UPDATE%')
                            """, Boolean.class));
                    if (!busy) TimeUnit.MILLISECONDS.sleep(30);
                }
                assertThat(busy).as("legacy retry is waiting for the budget row").isTrue();
            } finally {
                writer.commit();
            }
            assertThat(responseId(retry.get(10, TimeUnit.SECONDS).andExpect(status().isOk()))).isEqualTo(id.toString());
            assertThat(events(id.toString())).isEqualTo(2);
        }
    }

    @Test
    void ownershipCoversWithdrawalReportsAndPeriodActions() throws Exception {
        String id = create("30.00");
        withdraw("rui", id).andExpect(status().isNotFound());
        withdraw("mei", id).andExpect(status().isForbidden());
        withdraw("lin", id).andExpect(status().isOk())
                .andExpect(jsonPath("$.request.status").value("WITHDRAWN"))
                .andExpect(jsonPath("$.events[1].kind").value("WITHDRAWN"));
        assertThat(spent()).isZero();
        close("lin", "2026-12").andExpect(status().isForbidden());
        open("lin", "2027-01").andExpect(status().isForbidden());
        mvc.perform(get("/api/periods/2026-12/export.csv").with(user("lin"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/periods/2026-12/report").with(user("wen")))
                .andExpect(jsonPath("$.totals.requests").value(0))
                .andExpect(jsonPath("$.totals.recordedCents").value(0));
    }

    @Test
    void withdrawalAndApprovalAreMutuallyExclusiveAcrossSessions() throws Exception {
        String id = create("19.40");
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var approval = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return decision("mei", id, "APPROVED").andReturn().getResponse().getStatus();
            });
            var withdrawal = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return withdraw("lin", id).andReturn().getResponse().getStatus();
            });
            int approvalStatus = approval.get(10, TimeUnit.SECONDS);
            assertThat(new int[]{approvalStatus, withdrawal.get(10, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(spent()).isEqualTo(approvalStatus == 200 ? 1940 : 0);
            assertThat(events(id)).isEqualTo(2);
        }
    }

    @Test
    void filtersAndPaginatesWithinTheChosenPeriod() throws Exception {
        String oldest = create("10.00");
        String rejected = create("20.00");
        String newest = create("30.00");
        decision("mei", rejected, "REJECTED").andExpect(status().isOk());
        mvc.perform(get("/api/desk?period=2026-12&status=PENDING&size=1&page=1").with(user("lin")))
                .andExpect(jsonPath("$.overview.requests[0].id").value(newest))
                .andExpect(jsonPath("$.overview.page.matching").value(2));
        mvc.perform(get("/api/desk?period=2026-12&status=PENDING&size=1&page=2").with(user("lin")))
                .andExpect(jsonPath("$.overview.requests[0].id").value(oldest));
        mvc.perform(get("/api/desk?period=2026-99").with(user("lin"))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/desk?size=101").with(user("lin"))).andExpect(status().isBadRequest());
    }

    @Test
    void migrationPreservesExistingRequestsAndTheChargedAmount() {
        String previous = SCHEMA + "_upgrade";
        try {
            Flyway.configure().dataSource(db.getDataSource()).defaultSchema(previous).target("2").load().migrate();
            assertThat(db.queryForObject("SELECT count(*) FROM " + previous + ".spend_request", Long.class))
                    .isEqualTo(5);
            Flyway.configure().dataSource(db.getDataSource()).defaultSchema(previous).load().migrate();
            assertThat(db.queryForObject("SELECT count(*) FROM " + previous
                    + ".spend_request WHERE period_start = DATE '2026-12-01'", Long.class)).isEqualTo(5);
            assertThat(db.queryForObject("SELECT approved_cents FROM " + previous
                    + ".request_event WHERE kind = 'APPROVED'", Long.class)).isEqualTo(640000);
            assertThat(db.queryForObject("SELECT spent_cents FROM " + previous
                    + ".department_budget WHERE department = 'Engineering'", Long.class)).isEqualTo(640000);
        } finally {
            db.execute("DROP SCHEMA IF EXISTS " + previous + " CASCADE");
        }
    }

    private void assertOneApproval(String firstId, String secondId) throws Exception {
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return decision("mei", firstId, "APPROVED").andReturn().getResponse().getStatus();
            });
            var second = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return decision("mei", secondId, "APPROVED").andReturn().getResponse().getStatus();
            });
            assertThat(new int[]{first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(200, 409);
        }
    }

    private String create(String amount) throws Exception {
        return responseId(submit("lin", UUID.randomUUID(), amount).andExpect(status().isCreated()));
    }

    private ResultActions submit(String requester, UUID key, String amount) throws Exception {
        return mvc.perform(asJson(post("/api/requests").with(user(requester)).with(csrf()),
                Map.of("submissionKey", key, "title", "测试申请", "amount", amount, "note", "核对经费")));
    }

    private ResultActions submitInPeriod(String requester, UUID key, String amount, String period) throws Exception {
        return mvc.perform(asJson(post("/api/requests").with(user(requester)).with(csrf()),
                Map.of("submissionKey", key, "title", "测试申请", "amount", amount, "note", "核对经费", "period", period)));
    }

    private ResultActions decision(String reviewer, String id, String outcome) throws Exception {
        return mvc.perform(asJson(post("/api/requests/{id}/decision", id).with(user(reviewer)).with(csrf()),
                Map.of("outcome", outcome, "note", "已核对")));
    }

    private ResultActions withdraw(String requester, String id) throws Exception {
        return mvc.perform(asJson(post("/api/requests/{id}/withdraw", id).with(user(requester)).with(csrf()),
                Map.of("note", "本月取消采购")));
    }

    private ResultActions close(String reviewer, String period) throws Exception {
        return mvc.perform(asJson(post("/api/periods/{period}/close", period).with(user(reviewer)).with(csrf()),
                Map.of("note", "月末已核对")));
    }

    private ResultActions open(String reviewer, String period) throws Exception {
        return mvc.perform(asJson(post("/api/periods").with(user(reviewer)).with(csrf()),
                Map.of("period", period, "limit", "3000.00")));
    }

    private String export(String period) throws Exception {
        return mvc.perform(get("/api/periods/{period}/export.csv", period).with(user("mei")))
                .andExpect(status().isOk()).andExpect(header().exists("Content-Disposition"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private MockHttpServletRequestBuilder asJson(MockHttpServletRequestBuilder request, Map<String, ?> body)
            throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
    }

    private String responseId(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsByteArray()).get("id").asText();
    }

    private long spent() {
        return db.queryForObject("""
                SELECT spent_cents FROM department_budget
                WHERE department = 'Engineering' AND period_start = DATE '2026-12-01'
                """, Long.class);
    }

    private int events(String id) {
        return db.queryForObject("SELECT count(*) FROM request_event WHERE request_id = ?", Integer.class, UUID.fromString(id));
    }
}
