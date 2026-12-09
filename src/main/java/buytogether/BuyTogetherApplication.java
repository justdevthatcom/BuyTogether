package buytogether;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@SpringBootApplication
public class BuyTogetherApplication {
  private static final Logger log = LoggerFactory.getLogger(BuyTogetherApplication.class);

  public static void main(String[] args) {
    SpringApplication.run(BuyTogetherApplication.class, args);
  }

  @Bean
  @Profile("!postgres")
  BasketStore basketStore(@Value("${buytogether.basket-file}") String basketFile) throws IOException {
    Path file = Path.of(basketFile).toAbsolutePath().normalize();
    Files.createDirectories(file.getParent());
    log.info("Basket storage initialized: file");
    return new BasketStore(file);
  }

  @Bean
  @Profile("postgres")
  BasketStore postgresBasketStore(JdbcTemplate jdbc, TransactionTemplate transactions, JsonMapper json) {
    log.info("Basket storage initialized: PostgreSQL");
    return new BasketStore(new PostgresBasketJournal(jdbc, transactions, json));
  }
}
