package buytogether;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Profile("postgres")
public class EmailLoginService {
    public record Account(UUID userId, String email) {}

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final JavaMailSender mail;
    private final String sender;
    private final SecretKeySpec secret;

    public EmailLoginService(JdbcTemplate jdbc, TransactionTemplate transactions, JavaMailSender mail,
                             @Value("${buytogether.email.sender}") String sender,
                             @Value("${buytogether.email.code-secret}") String codeSecret) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.mail = mail;
        this.sender = sender;
        this.secret = new SecretKeySpec(codeSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM);
    }

    public void requestCode(String email) {
        String address = normalize(email);
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        transactions.executeWithoutResult(status -> {
            int updated = jdbc.update("""
                    INSERT INTO email_login_code (email, code_mac, expires_at, resend_after, attempts_left)
                    VALUES (?, ?, now() + interval '10 minutes', now() + interval '1 minute', 5)
                    ON CONFLICT (email) DO UPDATE SET
                        code_mac = EXCLUDED.code_mac,
                        expires_at = EXCLUDED.expires_at,
                        resend_after = EXCLUDED.resend_after,
                        attempts_left = EXCLUDED.attempts_left
                    WHERE email_login_code.resend_after <= now()
                    """, address, codeMac(address, code));
            if (updated != 0) {
                sendCode(address, code);
            }
        });
    }

    public Optional<Account> verify(String email, String code) {
        String address = normalize(email);
        return transactions.execute(status -> {
            var storedMacs = jdbc.query("""
                    SELECT code_mac FROM email_login_code
                    WHERE email = ? AND expires_at > now() AND attempts_left > 0
                    FOR UPDATE
                    """, (row, index) -> row.getBytes("code_mac"), address);
            if (storedMacs.isEmpty()) {
                return Optional.empty();
            }
            if (!MessageDigest.isEqual(storedMacs.get(0), codeMac(address, code))) {
                jdbc.update("UPDATE email_login_code SET attempts_left = attempts_left - 1 WHERE email = ?", address);
                return Optional.empty();
            }
            jdbc.update("DELETE FROM email_login_code WHERE email = ?", address);
            Account account = jdbc.queryForObject("""
                    INSERT INTO app_user (id, email) VALUES (?, ?)
                    ON CONFLICT (email) DO UPDATE SET email = EXCLUDED.email
                    RETURNING id, email
                    """, (row, index) -> new Account(row.getObject("id", UUID.class), row.getString("email")),
                    UUID.randomUUID(), address);
            return Optional.of(account);
        });
    }

    private byte[] codeMac(String email, String code) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(secret);
            return mac.doFinal((email + "\n" + code).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Cannot verify email login code", exception);
        }
    }

    private void sendCode(String email, String code) {
        var message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(email);
        message.setSubject("BuyTogether sign-in code");
        message.setText("Your BuyTogether code: " + code + "\nThis code expires in 10 minutes.");
        mail.send(message);
    }

    String displayName(UUID userId) {
        return jdbc.queryForObject("SELECT display_name FROM app_user WHERE id = ?", String.class, userId);
    }

    void updateDisplayName(UUID userId, String name) {
        String normalized = name == null ? "" : name.strip();
        jdbc.update("UPDATE app_user SET display_name = ? WHERE id = ?",
                normalized.isEmpty() ? null : normalized, userId);
    }

    static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
