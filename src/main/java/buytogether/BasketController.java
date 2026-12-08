package buytogether;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.List;
import java.util.Set;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import buytogether.BasketStore.Snapshot;
import buytogether.ShareCalculator.Item;

@RestController
@RequestMapping("/api/paid-basket")
public class BasketController {
    public record Position(@NotBlank String id, @NotNull @PositiveOrZero Long amountKopecks,
                           @NotEmpty List<@NotBlank String> participantIds) {}
    public record CreateBasket(@NotEmpty List<@NotNull @Valid Position> items) {}
    public record AddParticipant(@NotBlank String participantId, @NotEmpty Set<@NotBlank String> itemIds) {}
    public record ConfirmTransfer(@NotBlank String compensationId) {}

    private final BasketStore store;

    public BasketController(BasketStore store) {
        this.store = store;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Snapshot create(@Valid @RequestBody CreateBasket request) throws IOException {
        List<Item> items = request.items().stream()
                .map(item -> new Item(item.id(), item.amountKopecks(), item.participantIds()))
                .toList();
        return store.create(items);
    }

    @GetMapping
    public Snapshot load() throws IOException {
        return store.load();
    }

    @PostMapping("/participants")
    public Snapshot addParticipant(@Valid @RequestBody AddParticipant request) throws IOException {
        return store.addParticipant(request.participantId(), request.itemIds());
    }

    @PutMapping("/confirmations")
    public Snapshot confirm(@Valid @RequestBody ConfirmTransfer request) throws IOException {
        return store.confirm(request.compensationId());
    }

    @ExceptionHandler(NoSuchFileException.class)
    ProblemDetail missingBasket() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Paid basket does not exist");
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail conflictingBasket(IllegalStateException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalidRequest(IllegalArgumentException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(ArithmeticException.class)
    ProblemDetail amountOverflow() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Total amount is out of range");
    }
}
