package buytogether;

import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import buytogether.CollectionBasketService.Basket;
import buytogether.CollectionBasketService.Summary;

@RestController
@Profile("postgres")
@RequestMapping("/api/baskets")
public class CollectionBasketController {
    public record CreateBasket(@NotBlank @Size(max = 120) String title) {}
    public record AddItem(@NotBlank @Size(max = 120) String title,
                          @NotNull @PositiveOrZero Long amountKopecks) {}
    public record Join(@NotNull UUID inviteCode) {}

    private final CollectionBasketService baskets;

    public CollectionBasketController(CollectionBasketService baskets) {
        this.baskets = baskets;
    }

    @GetMapping
    public List<Summary> list(HttpServletRequest request) {
        return baskets.list(userId(request));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Basket create(@Valid @RequestBody CreateBasket basket, HttpServletRequest request) {
        return baskets.create(userId(request), basket.title());
    }

    @GetMapping("/{basketId}")
    public Basket load(@PathVariable UUID basketId, HttpServletRequest request) {
        return baskets.load(userId(request), basketId);
    }

    @PostMapping("/{basketId}/items")
    @ResponseStatus(HttpStatus.CREATED)
    public Basket addItem(@PathVariable UUID basketId, @Valid @RequestBody AddItem item,
                          HttpServletRequest request) {
        return baskets.addItem(userId(request), basketId, item.title(), item.amountKopecks());
    }

    @PutMapping("/{basketId}/open")
    public Basket open(@PathVariable UUID basketId, HttpServletRequest request) {
        return baskets.open(userId(request), basketId);
    }

    @GetMapping("/invitations/{inviteCode}")
    public Basket previewInvitation(@PathVariable UUID inviteCode, HttpServletRequest request) {
        return baskets.previewInvitation(userId(request), inviteCode);
    }

    @PostMapping("/join")
    public Basket join(@Valid @RequestBody Join invitation, HttpServletRequest request) {
        return baskets.join(userId(request), invitation.inviteCode());
    }

    @PutMapping("/{basketId}/items/{itemId}/participants/me")
    public Basket selectItem(@PathVariable UUID basketId, @PathVariable UUID itemId,
                             HttpServletRequest request) {
        return baskets.setParticipation(userId(request), basketId, itemId, true);
    }

    @DeleteMapping("/{basketId}/items/{itemId}/participants/me")
    public Basket leaveItem(@PathVariable UUID basketId, @PathVariable UUID itemId,
                            HttpServletRequest request) {
        return baskets.setParticipation(userId(request), basketId, itemId, false);
    }

    @DeleteMapping("/{basketId}/items/{itemId}/participants/{participantId}")
    public Basket removeParticipant(@PathVariable UUID basketId, @PathVariable UUID itemId,
                                    @PathVariable UUID participantId, HttpServletRequest request) {
        return baskets.removeParticipant(userId(request), basketId, itemId, participantId);
    }

    private static UUID userId(HttpServletRequest request) {
        return EmailLoginController.requireAccount(request).userId();
    }
}
