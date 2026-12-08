package buytogether;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class BuyTogetherApplication {
    public static void main(String[] args) {
        SpringApplication.run(BuyTogetherApplication.class, args);
    }

    @Bean
    BasketStore basketStore(@Value("${buytogether.basket-file}") String basketFile) throws IOException {
        Path file = Path.of(basketFile).toAbsolutePath().normalize();
        Files.createDirectories(file.getParent());
        return new BasketStore(file);
    }
}
