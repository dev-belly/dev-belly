package io.github.devbelly.spendgate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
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
        db.update("UPDATE department_budget SET limit_cents = 10000, spent_cents = 0");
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

    private ResultActions decision(String reviewer, String id, String outcome) throws Exception {
        return mvc.perform(asJson(post("/api/requests/{id}/decision", id).with(user(reviewer)).with(csrf()),
                Map.of("outcome", outcome, "note", "已核对")));
    }

    private MockHttpServletRequestBuilder asJson(MockHttpServletRequestBuilder request, Map<String, ?> body)
            throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
    }

    private String responseId(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsByteArray()).get("id").asText();
    }

    private long spent() {
        return db.queryForObject("SELECT spent_cents FROM department_budget WHERE department = 'Engineering'", Long.class);
    }

    private int events(String id) {
        return db.queryForObject("SELECT count(*) FROM request_event WHERE request_id = ?", Integer.class, UUID.fromString(id));
    }
}
