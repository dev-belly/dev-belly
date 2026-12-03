package io.github.devbelly.spendgate;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.StringJoiner;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class BudgetPeriods {
    private final JdbcClient db;

    BudgetPeriods(JdbcClient db) {
        this.db = db;
    }

    List<Budget> list(String department) {
        return db.sql("SELECT * FROM department_budget WHERE department = :department ORDER BY period_start DESC")
                .param("department", department).query(this::mapBudget).list();
    }

    Budget find(String department, LocalDate period, boolean lock) {
        return lookup(department, period, lock)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "找不到该预算期。"));
    }

    private Optional<Budget> lookup(String department, LocalDate period, boolean lock) {
        var sql = "SELECT * FROM department_budget WHERE department = :department AND period_start = :period";
        return scoped(sql + (lock ? " FOR UPDATE" : ""), department, period)
                .query(this::mapBudget).optional();
    }

    Optional<Budget> currentForUpdate(String department) {
        return db.sql("""
                SELECT * FROM department_budget WHERE department = :department AND closed_at IS NULL FOR UPDATE
                """)
                .param("department", department).query(this::mapBudget).optional();
    }

    void requireOpen(Budget budget) {
        if (budget.closedAt() != null) {
            throw new ResponseStatusException(CONFLICT, "该预算期已结账。");
        }
    }

    @Transactional
    public OpenResult open(Accounts.Employee employee, LocalDate period, long limitCents) {
        requireReviewer(employee);
        var latest = db.sql("""
                SELECT * FROM department_budget WHERE department = :department
                ORDER BY period_start DESC LIMIT 1 FOR UPDATE
                """)
                .param("department", employee.department()).query(this::mapBudget).single();
        // A second statement sees a peer's commit after waiting on the previous period.
        var existing = lookup(employee.department(), period, false);
        if (existing.isPresent()) {
            var previous = existing.get();
            if (previous.limitCents() == limitCents && previous.openedBy().equals(employee.username())) {
                return new OpenResult(previous, false);
            }
            throw new ResponseStatusException(CONFLICT, "该预算期已使用其他条件开启。");
        }
        if (latest.closedAt() == null || !latest.periodStart().plusMonths(1).equals(period)) {
            throw new ResponseStatusException(CONFLICT, "结账后可开启下一个自然月。");
        }
        int inserted = scoped("""
                INSERT INTO department_budget (department, period_start, limit_cents, opened_by)
                VALUES (:department, :period, :limit, :actor) ON CONFLICT DO NOTHING
                """, employee.department(), period)
                .param("limit", limitCents).param("actor", employee.username()).update();
        if (inserted == 0) {
            throw new ResponseStatusException(CONFLICT, "预算期已开启，请刷新工作台。");
        }
        return new OpenResult(find(employee.department(), period, false), true);
    }

    @Transactional
    public Budget close(Accounts.Employee employee, LocalDate period, String note) {
        requireReviewer(employee);
        var budget = find(employee.department(), period, true);
        if (budget.closedAt() != null && employee.username().equals(budget.closedBy()) && note.equals(budget.closeNote())) {
            return budget;
        }
        requireOpen(budget);
        var totals = totals(employee.department(), period, budget);
        if (totals.pending() != 0) {
            throw new ResponseStatusException(CONFLICT, "请先处理所有待审批申请。");
        }
        if (!totals.balanced()) {
            throw new ResponseStatusException(CONFLICT, "预算扣减与审批记录存在差异，暂无法结账。");
        }
        scoped("""
                UPDATE department_budget SET closed_at = clock_timestamp(), closed_by = :actor, close_note = :note
                WHERE department = :department AND period_start = :period
                """, employee.department(), period)
                .param("actor", employee.username()).param("note", note).update();
        return find(employee.department(), period, false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(Accounts.Employee employee, LocalDate period) {
        requireReviewer(employee);
        var budget = find(employee.department(), period, false);
        return new Report(budget, totals(employee.department(), period, budget));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public String export(Accounts.Employee employee, LocalDate period) {
        requireReviewer(employee);
        var budget = find(employee.department(), period, false);
        var totals = totals(employee.department(), period, budget);
        if (!totals.balanced()) {
            throw new ResponseStatusException(CONFLICT, "预算扣减与审批记录存在差异，请查看核对结果。");
        }
        var output = new StringBuilder("period,department,request_id,requester,title,status,requested_amount,"
                + "approved_amount,submitted_at,final_at,final_by\r\n");
        try (var lines = scoped("""
                SELECT request.*, final_event.at AS final_at, final_event.actor AS final_by,
                    coalesce(final_event.approved_cents, 0) AS approved_cents
                FROM spend_request AS request
                LEFT JOIN request_event AS final_event ON final_event.request_id = request.id
                    AND final_event.kind <> 'SUBMITTED'
                WHERE request.department = :department AND request.period_start = :period
                ORDER BY request.submitted_at, request.id
                """, employee.department(), period)
                .query((row, index) -> csvRow(period.toString(), employee.department(), row.getString("id"),
                        Accounts.byUsername(row.getString("requester")).name(), row.getString("title"),
                        row.getString("status"), decimalAmount(row.getLong("cents")),
                        decimalAmount(row.getLong("approved_cents")),
                        row.getObject("submitted_at", OffsetDateTime.class).toInstant().toString(),
                        isoTime(row.getObject("final_at", OffsetDateTime.class)), row.getString("final_by"))).stream()) {
            lines.forEachOrdered(line -> output.append(line).append("\r\n"));
        }
        return output.toString();
    }

    Totals totals(String department, LocalDate period, Budget budget) {
        return scoped("""
                SELECT count(*) AS requests,
                    count(*) FILTER (WHERE request.status = 'PENDING') AS pending,
                    coalesce(sum(request.cents) FILTER (WHERE request.status = 'APPROVED'), 0) AS approved_cents,
                    coalesce(sum(final_event.approved_cents), 0) AS event_cents,
                    count(*) FILTER (WHERE submission.id IS NULL OR
                        (CASE WHEN request.status = 'PENDING' THEN NULL ELSE request.status END)
                            IS DISTINCT FROM final_event.kind OR
                        (CASE WHEN request.status = 'APPROVED' THEN request.cents ELSE NULL END)
                            IS DISTINCT FROM final_event.approved_cents) AS event_mismatches
                FROM spend_request AS request
                LEFT JOIN request_event AS submission ON submission.request_id = request.id
                    AND submission.kind = 'SUBMITTED'
                LEFT JOIN request_event AS final_event ON final_event.request_id = request.id
                    AND final_event.kind <> 'SUBMITTED'
                WHERE request.department = :department AND request.period_start = :period
                """, department, period).query((row, index) -> {
                    long approved = row.getLong("approved_cents");
                    long eventCents = row.getLong("event_cents");
                    long mismatches = row.getLong("event_mismatches");
                    return new Totals(row.getLong("requests"), row.getLong("pending"), approved,
                            budget.spentCents(), eventCents, mismatches,
                            approved == budget.spentCents() && approved == eventCents && mismatches == 0);
                }).single();
    }

    private JdbcClient.StatementSpec scoped(String sql, String department, LocalDate period) {
        return db.sql(sql).param("department", department).param("period", period);
    }

    private Budget mapBudget(ResultSet row, int index) throws SQLException {
        return new Budget(row.getObject("period_start", LocalDate.class), row.getLong("limit_cents"),
                row.getLong("spent_cents"), row.getString("opened_by"), row.getObject("opened_at", OffsetDateTime.class),
                row.getString("closed_by"), row.getObject("closed_at", OffsetDateTime.class), row.getString("close_note"));
    }

    private void requireReviewer(Accounts.Employee employee) {
        if (!employee.reviewer()) {
            throw new ResponseStatusException(FORBIDDEN, "需要本部门审批人权限。");
        }
    }

    private String isoTime(OffsetDateTime time) {
        return time == null ? "" : time.toInstant().toString();
    }

    private String decimalAmount(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }

    private String csvRow(String... fields) {
        var row = new StringJoiner(",");
        for (String field : fields) {
            String value = field == null ? "" : field;
            String leading = value.stripLeading();
            if (!leading.isEmpty() && "=+-@".indexOf(leading.charAt(0)) >= 0) {
                value = "'" + value;
            }
            row.add("\"" + value.replace("\"", "\"\"") + "\"");
        }
        return row.toString();
    }

    record Budget(LocalDate periodStart, long limitCents, long spentCents, String openedBy, OffsetDateTime openedAt,
                  String closedBy, OffsetDateTime closedAt, String closeNote) {}

    record OpenResult(Budget budget, boolean created) {}

    record Totals(long requests, long pending, long approvedCents, long recordedCents, long eventCents, long eventMismatches,
                  boolean balanced) {}

    record Report(Budget budget, Totals totals) {}
}
