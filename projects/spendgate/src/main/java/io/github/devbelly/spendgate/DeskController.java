package io.github.devbelly.spendgate;

import java.security.Principal;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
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

    DeskController(DeskService service) {
        this.service = service;
    }

    @GetMapping("/desk")
    DeskResponse desk(Principal principal, CsrfToken csrf) {
        var employee = Accounts.byUsername(principal.getName());
        return new DeskResponse(employee, service.overview(employee),
                new RequestToken(csrf.getHeaderName(), csrf.getParameterName(), csrf.getToken()));
    }

    @GetMapping("/requests/{id}")
    DeskService.RequestDetail detail(Principal principal, @PathVariable UUID id) {
        return service.detail(Accounts.byUsername(principal.getName()), id);
    }

    @PostMapping("/requests")
    ResponseEntity<DeskService.SpendRequest> submit(Principal principal, @Valid @RequestBody Submission submission) {
        var result = service.submit(Accounts.byUsername(principal.getName()), submission);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.request());
    }

    @PostMapping("/requests/{id}/decision")
    DeskService.RequestDetail decide(Principal principal, @PathVariable UUID id, @Valid @RequestBody Decision decision) {
        return service.decide(Accounts.byUsername(principal.getName()), id, decision);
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
            @Pattern(regexp = "[0-9]{1,6}(?:\\.[0-9]{1,2})?", message = "金额最多六位整数和两位小数。") String amount) {}

    enum Outcome { APPROVED, REJECTED }

    record Decision(
            @NotNull(message = "请选择审批结果。") Outcome outcome,
            @NotBlank(message = "请填写审批意见。") @Size(max = 280, message = "审批意见最多 280 个字符。") String note) {}

    record DeskResponse(Accounts.Employee employee, DeskService.Overview overview, RequestToken csrf) {}

    record RequestToken(String headerName, String parameterName, String token) {}
}
