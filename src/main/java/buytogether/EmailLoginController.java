package buytogether;

import java.time.Instant;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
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
    private static final String PASSWORD_SETUP_UNTIL = "buytogether.password-setup-until";

    public record RequestCode(@NotBlank @Email @Size(max = 254) String email) {}
    public record VerifyCode(@NotBlank @Email @Size(max = 254) String email,
                             @NotBlank @Pattern(regexp = "[0-9]{6}") String code) {}

    public record PasswordLogin(@NotBlank @Email @Size(max = 254) String email,
                                @NotEmpty String password) {}
    public record SetPassword(@NotEmpty String password) {}
    public record UpdateProfile(@Size(max = 120) String displayName) {}
    public record SessionInfo(UUID userId, String email, boolean canSetPassword, String displayName) {}

    private record PasswordSetupGrant(Instant expiresAt) {}

    private final EmailLoginService login;
    private final PasswordLoginService passwords;

    public EmailLoginController(EmailLoginService login, PasswordLoginService passwords) {
        this.login = login;
        this.passwords = passwords;
    }

    @PostMapping("/code")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void requestCode(@Valid @RequestBody RequestCode request) {
        login.requestCode(request.email());
    }

    @PostMapping("/verify")
    public SessionInfo verify(@Valid @RequestBody VerifyCode request, HttpServletRequest servletRequest) {
        var account = login.verify(request.email(), request.code())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired code"));
        HttpSession session = startSession(servletRequest, account);
        session.setAttribute(PASSWORD_SETUP_UNTIL, new PasswordSetupGrant(Instant.now().plusSeconds(600)));
        return sessionInfo(account, session);
    }

    @PostMapping("/password")
    public SessionInfo passwordLogin(@Valid @RequestBody PasswordLogin request, HttpServletRequest servletRequest) {
        var account = passwords.login(request.email(), request.password())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Email or password not accepted"));
        return sessionInfo(account, startSession(servletRequest, account));
    }

    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setPassword(@Valid @RequestBody SetPassword request, HttpServletRequest servletRequest) {
        var account = requireAccount(servletRequest);
        HttpSession session = servletRequest.getSession(false);
        if (!(session.getAttribute(PASSWORD_SETUP_UNTIL) instanceof PasswordSetupGrant grant)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Confirm your email with a new code");
        }
        synchronized (grant) {
            if (!canSetPassword(session)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Confirm your email with a new code");
            }
            passwords.setPassword(account.userId(), request.password());
            session.removeAttribute(PASSWORD_SETUP_UNTIL);
        }
    }

    @PutMapping("/profile")
    public SessionInfo updateProfile(@Valid @RequestBody UpdateProfile request, HttpServletRequest servletRequest) {
        var account = requireAccount(servletRequest);
        login.updateDisplayName(account.userId(), request.displayName());
        return sessionInfo(account, servletRequest.getSession(false));
    }

    @GetMapping("/session")
    public SessionInfo session(HttpServletRequest request) {
        return sessionInfo(requireAccount(request), request.getSession(false));
    }

    private SessionInfo sessionInfo(EmailLoginService.Account account, HttpSession session) {
        return new SessionInfo(account.userId(), account.email(), canSetPassword(session),
                login.displayName(account.userId()));
    }

    private static boolean canSetPassword(HttpSession session) {
        return session.getAttribute(PASSWORD_SETUP_UNTIL) instanceof PasswordSetupGrant grant
                && Instant.now().isBefore(grant.expiresAt());
    }

    private static HttpSession startSession(HttpServletRequest request, EmailLoginService.Account account) {
        signOut(request.getSession(false));
        HttpSession session = request.getSession(true);
        session.setAttribute(ACCOUNT, account);
        return session;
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
