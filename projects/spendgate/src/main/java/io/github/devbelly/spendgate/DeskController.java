package io.github.devbelly.spendgate;

import java.security.Principal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@Controller
class PagesController {
    @GetMapping("/login")
    String login() {
        return "login";
    }
}

@RestController
@RequestMapping("/api")
class DeskController {
    private final DeskService service;
    private final BudgetPeriods periods;

    DeskController(DeskService service, BudgetPeriods periods) {
        this.service = service;
        this.periods = periods;
    }

    @GetMapping("/desk")
    DeskResponse desk(Principal principal, CsrfToken csrf, @RequestParam(required = false) String period,
                      @RequestParam(required = false) DeskService.Status status,
                      @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "100") int size) {
        if (page < 1 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "页码从 1 开始，每页可查询 1 到 100 条。");
        }
        var employee = Accounts.byUsername(principal.getName());
        return new DeskResponse(employee, service.overview(employee, optionalMonth(period), status, page, size),
                new RequestToken(csrf.getHeaderName(), csrf.getParameterName(), csrf.getToken()));
    }

    @GetMapping("/requests/{id}")
    DeskService.RequestDetail detail(Principal principal, @PathVariable UUID id) {
        return service.detail(Accounts.byUsername(principal.getName()), id);
    }

    @PostMapping("/requests")
    ResponseEntity<DeskService.SpendRequest> submit(Principal principal, @Valid @RequestBody Submission submission) {
        var result = service.submit(Accounts.byUsername(principal.getName()), submission, optionalMonth(submission.period()));
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.request());
    }

    @PostMapping("/requests/{id}/decision")
    DeskService.RequestDetail decide(Principal principal, @PathVariable UUID id, @Valid @RequestBody Decision decision) {
        return service.decide(Accounts.byUsername(principal.getName()), id, decision);
    }

    @PostMapping("/requests/{id}/withdraw")
    DeskService.RequestDetail withdraw(Principal principal, @PathVariable UUID id, @Valid @RequestBody Note body) {
        return service.withdraw(Accounts.byUsername(principal.getName()), id, body.note());
    }

    @PostMapping("/periods")
    ResponseEntity<BudgetPeriods.Budget> open(Principal principal, @Valid @RequestBody NewPeriod body) {
        var result = periods.open(Accounts.byUsername(principal.getName()),
                month(body.period()), DeskService.positiveCents(body.limit()));
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.budget());
    }

    @PostMapping("/periods/{period}/close")
    BudgetPeriods.Budget close(Principal principal, @PathVariable String period, @Valid @RequestBody Note body) {
        return periods.close(Accounts.byUsername(principal.getName()), month(period), DeskService.cleanText(body.note()));
    }

    @GetMapping("/periods/{period}/report")
    BudgetPeriods.Report report(Principal principal, @PathVariable String period) {
        return periods.report(Accounts.byUsername(principal.getName()), month(period));
    }

    @GetMapping("/periods/{period}/export.csv")
    ResponseEntity<String> export(Principal principal, @PathVariable String period) {
        var employee = Accounts.byUsername(principal.getName());
        String csv = periods.export(employee, month(period));
        String filename = "spendgate-" + employee.department().toLowerCase(Locale.ROOT) + "-" + period + ".csv";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .body("\uFEFF" + csv);
    }

    private LocalDate optionalMonth(String value) {
        return value == null ? null : month(value);
    }

    private LocalDate month(String value) {
        try {
            if (!value.matches("[0-9]{4}-[0-9]{2}") || value.startsWith("0000")) {
                throw new DateTimeParseException("month", value, 0);
            }
            return YearMonth.parse(value).atDay(1);
        } catch (DateTimeParseException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "预算期格式应为 YYYY-MM。");
        }
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail domainError(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(), error.getReason());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidInput(MethodArgumentNotValidException error) {
        var field = error.getBindingResult().getFieldError();
        String hint = field == null ? "请检查提交内容。" : field.getDefaultMessage();
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, hint);
    }

    record Submission(
            @NotNull(message = "缺少提交编号。") UUID submissionKey,
            @NotBlank(message = "请填写申请标题。") @Size(max = 80, message = "标题最多 80 个字符。") String title,
            @NotBlank(message = "请填写用途说明。") @Size(max = 280, message = "用途说明最多 280 个字符。") String note,
            @NotBlank(message = "请填写申请金额。")
            @Pattern(regexp = "[0-9]{1,6}(?:\\.[0-9]{1,2})?", message = "金额最多六位整数和两位小数。") String amount,
            String period) {}

    enum Outcome { APPROVED, REJECTED }

    record Decision(
            @NotNull(message = "请选择审批结果。") Outcome outcome,
            @NotBlank(message = "请填写审批意见。") @Size(max = 280, message = "审批意见最多 280 个字符。") String note) {}

    record Note(@NotBlank(message = "请填写说明。") @Size(max = 280, message = "说明最多 280 个字符。") String note) {}

    record NewPeriod(
            @NotBlank(message = "请选择预算期。") String period,
            @NotBlank(message = "请填写预算上限。")
            @Pattern(regexp = "[0-9]{1,7}(?:\\.[0-9]{1,2})?", message = "预算最多七位整数和两位小数。") String limit) {}

    record DeskResponse(Accounts.Employee employee, DeskService.Overview overview, RequestToken csrf) {}

    record RequestToken(String headerName, String parameterName, String token) {}
}
