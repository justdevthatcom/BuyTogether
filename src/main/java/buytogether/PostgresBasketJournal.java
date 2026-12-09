package buytogether;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.NoSuchFileException;
import java.util.Properties;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

final class PostgresBasketJournal implements BasketStore.Storage {
    private static final String ROW = "SELECT journal FROM paid_basket WHERE singleton_id = 1 FOR UPDATE";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final JsonMapper json;

    PostgresBasketJournal(JdbcTemplate jdbc, TransactionTemplate transactions, JsonMapper json) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.json = json;
    }

    @Override
    public boolean exists() {
        return jdbc.queryForObject(ROW, String.class) != null;
    }

    @Override
    public Properties read() throws IOException {
        String journal = jdbc.queryForObject(ROW, String.class);
        if (journal == null) {
            throw new NoSuchFileException("paid-basket");
        }
        return json.readValue(journal, Properties.class);
    }

    @Override
    public void write(Properties journal) {
        jdbc.update("UPDATE paid_basket SET journal = CAST(? AS jsonb) WHERE singleton_id = 1",
                json.writeValueAsString(journal));
    }

    @Override
    public <T> T locked(BasketStore.Operation<T> operation) throws IOException {
        try {
            return transactions.execute(status -> {
                try {
                    return operation.run();
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
            });
        } catch (UncheckedIOException exception) {
            throw exception.getCause();
        }
    }
}
