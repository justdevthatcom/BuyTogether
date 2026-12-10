package buytogether;

import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import buytogether.EmailLoginService.Account;

@Service
@Profile("postgres")
public class PasswordLoginService {
    private static final String HASH_PREFIX = "{pbkdf2@SpringSecurity_v5_8}";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Pbkdf2PasswordEncoder encoder = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final String dummyHash = encoder.encode(UUID.randomUUID().toString());

    public PasswordLoginService(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    public void setPassword(UUID userId, String password) {
        jdbc.update("""
                UPDATE app_user
                SET password_hash = ?, password_failed_attempts = 0, password_retry_at = NULL
                WHERE id = ?
                """, HASH_PREFIX + encoder.encode(password), userId);
    }

    public Optional<Account> login(String email, String password) {
        String address = EmailLoginService.normalize(email);
        return transactions.execute(status -> {
            var users = jdbc.query("""
                    SELECT id, password_hash, COALESCE(password_retry_at > now(), false) AS blocked
                    FROM app_user WHERE email = ? FOR UPDATE
                    """, (row, index) -> new Credential(row.getObject("id", UUID.class),
                    row.getString("password_hash"), row.getBoolean("blocked")), address);
            if (users.isEmpty() || users.get(0).hash() == null) {
                encoder.matches(password, dummyHash);
                return Optional.empty();
            }
            Credential credential = users.get(0);
            if (credential.blocked()) {
                return Optional.empty();
            }
            if (!credential.hash().startsWith(HASH_PREFIX)
                    || !encoder.matches(password, credential.hash().substring(HASH_PREFIX.length()))) {
                jdbc.update("""
                        UPDATE app_user SET
                            password_retry_at = CASE WHEN password_failed_attempts = 4
                                THEN now() + interval '1 minute' ELSE NULL END,
                            password_failed_attempts = (password_failed_attempts + 1) % 5
                        WHERE id = ?
                        """, credential.id());
                return Optional.empty();
            }
            jdbc.update("""
                    UPDATE app_user SET password_failed_attempts = 0, password_retry_at = NULL WHERE id = ?
                    """, credential.id());
            return Optional.of(new Account(credential.id(), address));
        });
    }

    private record Credential(UUID id, String hash, boolean blocked) {}
}
