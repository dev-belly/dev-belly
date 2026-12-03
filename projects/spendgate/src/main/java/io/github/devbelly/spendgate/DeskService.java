package io.github.devbelly.spendgate;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class DeskService {
    private static final String VISIBLE = "department = :department AND (:reviewer OR requester = :viewer)";
    private final JdbcClient db;

    DeskService(JdbcClient db) {
        this.db = db;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Overview overview(Accounts.Employee employee) {
        Budget budget = db.sql("""
                SELECT period_start, limit_cents, spent_cents
                FROM department_budget WHERE department = :department
                """)
                .param("department", employee.department())
                .query((row, index) -> new Budget(row.getObject("period_start", LocalDate.class),
                        row.getLong("limit_cents"), row.getLong("spent_cents")))
                .single();
        Counts counts = scoped("""
                SELECT count(*) FILTER (WHERE status = 'PENDING') AS pending,
                       count(*) FILTER (WHERE status = 'APPROVED') AS approved,
                       count(*) FILTER (WHERE status = 'REJECTED') AS rejected
                FROM spend_request WHERE
                """ + VISIBLE, employee)
                .query((row, index) -> new Counts(row.getLong("pending"),
                        row.getLong("approved"), row.getLong("rejected")))
                .single();
        var requests = scoped("SELECT * FROM spend_request WHERE " + VISIBLE
                + " ORDER BY submitted_at DESC, id DESC LIMIT 100", employee)
                .query(this::mapRequest).list();
        return new Overview(budget, counts, requests);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RequestDetail detail(Accounts.Employee employee, UUID id) {
        return new RequestDetail(getVisible(employee, id, false), events(id));
    }

    @Transactional
    public SubmissionResult submit(Accounts.Employee employee, DeskController.Submission submission) {
        if (employee.reviewer()) {
            throw new ResponseStatusException(FORBIDDEN, "请用申请人账号提交。");
        }
        long cents = new BigDecimal(submission.amount()).movePointRight(2).longValueExact();
        if (cents <= 0) {
            throw new ResponseStatusException(BAD_REQUEST, "申请金额须大于零。");
        }
        String title = cleanText(submission.title());
        String note = cleanText(submission.note());
        UUID id = UUID.randomUUID();
        boolean created = db.sql("""
                INSERT INTO spend_request (id, submission_key, requester, department, title, note, cents)
                VALUES (:id, :key, :requester, :department, :title, :note, :cents)
                ON CONFLICT (requester, submission_key) DO NOTHING
                """)
                .param("id", id).param("key", submission.submissionKey()).param("requester", employee.username())
                .param("department", employee.department()).param("title", title).param("note", note)
                .param("cents", cents).update() == 1;
        if (created) {
            appendEvent(id, employee, "SUBMITTED", "");
        }
        SpendRequest stored = db.sql("SELECT * FROM spend_request WHERE requester = :requester AND submission_key = :key")
                .param("requester", employee.username()).param("key", submission.submissionKey())
                .query(this::mapRequest).single();
        if (!stored.title().equals(title) || !stored.note().equals(note) || stored.cents() != cents) {
            throw new ResponseStatusException(CONFLICT, "提交编号已经用于另一份申请。");
        }
        return new SubmissionResult(stored, created);
    }

    @Transactional
    public RequestDetail decide(Accounts.Employee employee, UUID id, DeskController.Decision decision) {
        if (!employee.reviewer()) {
            throw new ResponseStatusException(FORBIDDEN, "当前账号没有审批权限。");
        }
        SpendRequest request = getVisible(employee, id, true);
        if (!request.status().equals("PENDING")) {
            throw new ResponseStatusException(CONFLICT, "这条申请已经处理。请刷新审批队列。");
        }
        String note = cleanText(decision.note());
        if (decision.outcome() == DeskController.Outcome.APPROVED) {
            int charged = db.sql("""
                    UPDATE department_budget SET spent_cents = spent_cents + :cents
                    WHERE department = :department AND limit_cents - spent_cents >= :cents
                    """)
                    .param("department", employee.department()).param("cents", request.cents()).update();
            if (charged == 0) {
                throw new ResponseStatusException(CONFLICT, "部门可用额度不足，申请仍待审批。");
            }
        }
        String outcome = decision.outcome().name();
        db.sql("UPDATE spend_request SET status = :status WHERE id = :id")
                .param("status", outcome).param("id", id).update();
        appendEvent(id, employee, outcome, note);
        return new RequestDetail(getVisible(employee, id, false), events(id));
    }

    private SpendRequest getVisible(Accounts.Employee employee, UUID id, boolean lock) {
        String sql = "SELECT * FROM spend_request WHERE id = :id AND " + VISIBLE + (lock ? " FOR UPDATE" : "");
        return scoped(sql, employee).param("id", id).query(this::mapRequest).optional()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "找不到这条申请。"));
    }

    private JdbcClient.StatementSpec scoped(String sql, Accounts.Employee employee) {
        return db.sql(sql).param("department", employee.department())
                .param("reviewer", employee.reviewer()).param("viewer", employee.username());
    }

    private void appendEvent(UUID id, Accounts.Employee employee, String kind, String note) {
        db.sql("INSERT INTO request_event (request_id, actor, kind, note) VALUES (:id, :actor, :kind, :note)")
                .param("id", id).param("actor", employee.username()).param("kind", kind).param("note", note).update();
    }

    private List<Event> events(UUID id) {
        return db.sql("SELECT actor, kind, note, at FROM request_event WHERE request_id = :id ORDER BY id")
                .param("id", id).query((row, index) -> new Event(
                        Accounts.byUsername(row.getString("actor")).name(), row.getString("kind"),
                        row.getString("note"), row.getObject("at", OffsetDateTime.class))).list();
    }

    private SpendRequest mapRequest(ResultSet row, int index) throws SQLException {
        return new SpendRequest(row.getObject("id", UUID.class), Accounts.byUsername(row.getString("requester")).name(),
                row.getString("title"), row.getString("note"), row.getLong("cents"), row.getString("status"),
                row.getObject("submitted_at", OffsetDateTime.class));
    }

    private String cleanText(String value) {
        String clean = value.strip();
        if (clean.isBlank() || clean.codePoints().anyMatch(code -> code == 0 || code >= 0xD800 && code <= 0xDFFF)) {
            throw new ResponseStatusException(BAD_REQUEST, "文本中包含无效字符，或没有填写内容。");
        }
        return clean;
    }

    record Budget(LocalDate periodStart, long limitCents, long spentCents) {}

    record Counts(long pending, long approved, long rejected) {}

    record Overview(Budget budget, Counts counts, List<SpendRequest> requests) {}

    record SpendRequest(UUID id, String requester, String title, String note, long cents, String status,
                        OffsetDateTime submittedAt) {}

    record Event(String actor, String kind, String note, OffsetDateTime at) {}

    record RequestDetail(SpendRequest request, List<Event> events) {}

    record SubmissionResult(SpendRequest request, boolean created) {}
}
