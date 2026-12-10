package buytogether;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("postgres")
@RequestMapping("/api/auth/email")
public class EmailLoginController {
    private static final String ACCOUNT = "buytogether.account";

    public record RequestCode(@NotBlank @Email @Size(max = 254) String email) {}
    public record VerifyCode(@NotBlank @Email @Size(max = 254) String email,
                             @NotBlank @Pattern(regexp = "[0-9]{6}") String code) {}

    private final EmailLoginService login;

    public EmailLoginController(EmailLoginService login) {
        this.login = login;
    }

    @PostMapping("/code")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void requestCode(@Valid @RequestBody RequestCode request) {
        login.requestCode(request.email());
    }

    @PostMapping("/verify")
    public EmailLoginService.Account verify(@Valid @RequestBody VerifyCode request,
                                            HttpServletRequest servletRequest) {
        var account = login.verify(request.email(), request.code())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired code"));
        signOut(servletRequest.getSession(false));
        servletRequest.getSession(true).setAttribute(ACCOUNT, account);
        return account;
    }

    @GetMapping("/session")
    public EmailLoginService.Account session(HttpServletRequest request) {
        return requireAccount(request);
    }

    static EmailLoginService.Account requireAccount(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null && session.getAttribute(ACCOUNT) instanceof EmailLoginService.Account account) {
            return account;
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    @DeleteMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void signOut(HttpServletRequest request) {
        signOut(request.getSession(false));
    }

    private static void signOut(HttpSession session) {
        if (session != null) {
            session.invalidate();
        }
    }

    @ExceptionHandler(MailException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public void mailUnavailable() {
    }
}
