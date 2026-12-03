package io.github.devbelly.spendgate;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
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
    private final BudgetPeriods periods;

    DeskService(JdbcClient db, BudgetPeriods periods) {
        this.db = db;
        this.periods = periods;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Overview overview(Accounts.Employee employee, LocalDate requestedPeriod, Status status, int requestedPage,
                             int pageSize) {
        var availablePeriods = periods.list(employee.department());
        var budget = requestedPeriod == null ? availablePeriods.getFirst() : availablePeriods.stream()
                .filter(entry -> entry.periodStart().equals(requestedPeriod)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "找不到该预算期。"));
        Counts counts = scoped("""
                SELECT count(*) FILTER (WHERE status = 'PENDING') AS pending,
                       count(*) FILTER (WHERE status = 'APPROVED') AS approved,
                       count(*) FILTER (WHERE status = 'REJECTED') AS rejected,
                       count(*) FILTER (WHERE status = 'WITHDRAWN') AS withdrawn
                FROM spend_request WHERE
                """ + VISIBLE + " AND period_start = :period", employee)
                .param("period", budget.periodStart())
                .query((row, index) -> new Counts(row.getLong("pending"),
                        row.getLong("approved"), row.getLong("rejected"), row.getLong("withdrawn")))
                .single();
        long matching = counts.forStatus(status);
        long pages = Math.max(1, (matching + pageSize - 1) / pageSize);
        int page = (int) Math.min(requestedPage, pages);
        var requests = scoped("SELECT * FROM spend_request WHERE " + VISIBLE + " " + """
                AND period_start = :period AND (:status = '' OR status = :status)
                ORDER BY submitted_at DESC, id DESC LIMIT :size OFFSET :offset
                """, employee).param("period", budget.periodStart()).param("status", status == null ? "" : status.name())
                .param("size", pageSize).param("offset", (page - 1L) * pageSize)
                .query(this::mapRequest).list();
        var reconciliation = employee.reviewer() ? periods.totals(employee.department(), budget.periodStart(), budget) : null;
        return new Overview(budget, counts, requests, availablePeriods, new Page(page, pages, matching, pageSize),
                reconciliation);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RequestDetail detail(Accounts.Employee employee, UUID id) {
        return new RequestDetail(getVisible(employee, id, false), events(id));
    }

    @Transactional
    public SubmissionResult submit(Accounts.Employee employee, DeskController.Submission submission, LocalDate period) {
        if (employee.reviewer()) {
            throw new ResponseStatusException(FORBIDDEN, "请用申请人账号提交。");
        }
        long cents = positiveCents(submission.amount());
        String title = cleanText(submission.title());
        String note = cleanText(submission.note());
        var prior = findSubmission(employee, submission.submissionKey());
        if (prior.isPresent()) {
            return replay(prior.get(), period, title, note, cents);
        }
        var available = period == null ? periods.currentForUpdate(employee.department())
                : Optional.of(periods.find(employee.department(), period, true));
        prior = findSubmission(employee, submission.submissionKey());
        if (prior.isPresent()) {
            return replay(prior.get(), period, title, note, cents);
        }
        var budget = available.orElseThrow(
                () -> new ResponseStatusException(CONFLICT, "部门当前没有开放的预算期。"));
        periods.requireOpen(budget);
        UUID id = UUID.randomUUID();
        boolean created = db.sql("""
                INSERT INTO spend_request (id, submission_key, requester, department, period_start, title, note, cents)
                VALUES (:id, :key, :requester, :department, :period, :title, :note, :cents)
                ON CONFLICT (requester, submission_key) DO NOTHING
                """)
                .param("id", id).param("key", submission.submissionKey()).param("requester", employee.username())
                .param("department", employee.department()).param("period", budget.periodStart()).param("title", title).param("note", note)
                .param("cents", cents).update() == 1;
        if (created) {
            appendEvent(id, employee, "SUBMITTED", "", null);
        }
        var stored = findSubmission(employee, submission.submissionKey()).orElseThrow();
        return created ? new SubmissionResult(stored, true) : replay(stored, period, title, note, cents);
    }

    @Transactional
    public RequestDetail decide(Accounts.Employee employee, UUID id, DeskController.Decision decision) {
        if (!employee.reviewer()) {
            throw new ResponseStatusException(FORBIDDEN, "当前账号没有审批权限。");
        }
        SpendRequest request = lockPending(employee, id);
        String note = cleanText(decision.note());
        if (decision.outcome() == DeskController.Outcome.APPROVED) {
            int charged = db.sql("""
                    UPDATE department_budget SET spent_cents = spent_cents + :cents
                    WHERE department = :department AND period_start = :period AND limit_cents - spent_cents >= :cents
                    """)
                    .param("department", employee.department()).param("period", request.periodStart())
                    .param("cents", request.cents()).update();
            if (charged == 0) {
                throw new ResponseStatusException(CONFLICT, "部门可用额度不足，申请仍待审批。");
            }
        }
        var outcome = Status.valueOf(decision.outcome().name());
        return finish(employee, id, outcome, note, outcome == Status.APPROVED ? request.cents() : null);
    }

    @Transactional
    public RequestDetail withdraw(Accounts.Employee employee, UUID id, String note) {
        if (employee.reviewer()) {
            throw new ResponseStatusException(FORBIDDEN, "只有申请人本人可以撤回。");
        }
        lockPending(employee, id);
        return finish(employee, id, Status.WITHDRAWN, cleanText(note), null);
    }

    private RequestDetail finish(Accounts.Employee employee, UUID id, Status outcome, String note, Long cents) {
        db.sql("UPDATE spend_request SET status = :status WHERE id = :id")
                .param("status", outcome.name()).param("id", id).update();
        appendEvent(id, employee, outcome.name(), note, cents);
        return new RequestDetail(getVisible(employee, id, false), events(id));
    }

    private SpendRequest lockPending(Accounts.Employee employee, UUID id) {
        var current = getVisible(employee, id, false);
        periods.requireOpen(periods.find(employee.department(), current.periodStart(), true));
        var locked = getVisible(employee, id, true);
        if (locked.status() != Status.PENDING) {
            throw new ResponseStatusException(CONFLICT, "这条申请已经处理。请刷新审批队列。");
        }
        return locked;
    }

    private Optional<SpendRequest> findSubmission(Accounts.Employee employee, UUID key) {
        return db.sql("SELECT * FROM spend_request WHERE requester = :requester AND submission_key = :key")
                .param("requester", employee.username()).param("key", key)
                .query(this::mapRequest).optional();
    }

    private SubmissionResult replay(SpendRequest stored, LocalDate period, String title, String note, long cents) {
        if ((period != null && !stored.periodStart().equals(period)) || !stored.title().equals(title)
                || !stored.note().equals(note) || stored.cents() != cents) {
            throw new ResponseStatusException(CONFLICT, "提交编号已经用于另一份申请。");
        }
        return new SubmissionResult(stored, false);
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

    private void appendEvent(UUID id, Accounts.Employee employee, String kind, String note, Long cents) {
        db.sql("""
                INSERT INTO request_event (request_id, actor, kind, note, approved_cents)
                VALUES (:id, :actor, :kind, :note, :cents)
                """).param("id", id).param("actor", employee.username()).param("kind", kind)
                .param("note", note).param("cents", cents, Types.BIGINT).update();
    }

    private List<Event> events(UUID id) {
        return db.sql("SELECT actor, kind, note, at, approved_cents FROM request_event WHERE request_id = :id ORDER BY id")
                .param("id", id).query((row, index) -> new Event(
                        Accounts.byUsername(row.getString("actor")).name(), row.getString("kind"),
                        row.getString("note"), row.getObject("at", OffsetDateTime.class),
                        row.getObject("approved_cents", Long.class))).list();
    }

    private SpendRequest mapRequest(ResultSet row, int index) throws SQLException {
        return new SpendRequest(row.getObject("id", UUID.class), Accounts.byUsername(row.getString("requester")).name(),
                row.getString("title"), row.getString("note"), row.getLong("cents"), Status.valueOf(row.getString("status")),
                row.getObject("submitted_at", OffsetDateTime.class), row.getObject("period_start", LocalDate.class));
    }

    static String cleanText(String value) {
        String clean = value.strip();
        if (clean.isBlank() || clean.codePoints().anyMatch(code -> code == 0 || code >= 0xD800 && code <= 0xDFFF)) {
            throw new ResponseStatusException(BAD_REQUEST, "文本中包含无效字符，或没有填写内容。");
        }
        return clean;
    }

    static long positiveCents(String amount) {
        long cents = new BigDecimal(amount).movePointRight(2).longValueExact();
        if (cents <= 0) throw new ResponseStatusException(BAD_REQUEST, "金额须大于零。");
        return cents;
    }

    enum Status { PENDING, APPROVED, REJECTED, WITHDRAWN }

    record Counts(long pending, long approved, long rejected, long withdrawn) {
        long forStatus(Status status) {
            return status == null ? pending + approved + rejected + withdrawn : switch (status) {
                case PENDING -> pending;
                case APPROVED -> approved;
                case REJECTED -> rejected;
                case WITHDRAWN -> withdrawn;
            };
        }
    }

    record Page(int number, long pages, long matching, int size) {}

    record Overview(BudgetPeriods.Budget budget, Counts counts, List<SpendRequest> requests,
                    List<BudgetPeriods.Budget> periods, Page page, BudgetPeriods.Totals reconciliation) {}

    record SpendRequest(UUID id, String requester, String title, String note, long cents, Status status,
                        OffsetDateTime submittedAt, LocalDate periodStart) {}

    record Event(String actor, String kind, String note, OffsetDateTime at, Long approvedCents) {}

    record RequestDetail(SpendRequest request, List<Event> events) {}

    record SubmissionResult(SpendRequest request, boolean created) {}
}
