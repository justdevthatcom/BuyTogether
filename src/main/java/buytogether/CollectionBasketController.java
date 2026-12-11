package buytogether;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import buytogether.CollectionBasketService.Basket;
import buytogether.CollectionBasketService.Summary;
import buytogether.CollectionBasketService.Status;

@RestController
@Profile("postgres")
@RequestMapping("/api/baskets")
public class CollectionBasketController {
    public record CreateBasket(@NotBlank @Size(max = 120) String title,
                               @Size(max = BasketIcon.MAX_BASE64_LENGTH) String iconPng) {}
    public record ItemDetails(@NotBlank @Size(max = 120) String title,
                          @NotNull @PositiveOrZero Long amountKopecks) {}
    public record ChangeStatus(@NotNull Status status) {}
    public record Join(@NotNull UUID inviteCode) {}

    private final CollectionBasketService baskets;

    private final CollectionBasketEvents events;

    public CollectionBasketController(CollectionBasketService baskets, CollectionBasketEvents events) {
        this.baskets = baskets;
        this.events = events;
    }

    @GetMapping
    public List<Summary> list(HttpServletRequest request) {
        return baskets.list(userId(request));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Basket create(@Valid @RequestBody CreateBasket basket, HttpServletRequest request) {
        return baskets.create(userId(request), basket.title(), BasketIcon.read(basket.iconPng()));
    }

    @GetMapping("/{basketId}")
    public Basket load(@PathVariable UUID basketId, HttpServletRequest request) {
        return baskets.load(userId(request), basketId);
    }

    @GetMapping(path = "/{basketId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable UUID basketId, HttpServletRequest request) throws IOException {
        HttpSession session = request.getSession(false);
        baskets.verifyEventAccess(userId(request), basketId);
        return events.subscribe(basketId, session);
    }

    @PostMapping("/{basketId}/items")
    @ResponseStatus(HttpStatus.CREATED)
    public Basket addItem(@PathVariable UUID basketId, @Valid @RequestBody ItemDetails item,
                          HttpServletRequest request) {
        return baskets.addItem(userId(request), basketId, item.title(), item.amountKopecks());
    }

    @PutMapping("/{basketId}/items/{itemId}")
    public Basket editItem(@PathVariable UUID basketId, @PathVariable UUID itemId,
                           @Valid @RequestBody ItemDetails item, HttpServletRequest request) {
        return baskets.editItem(userId(request), basketId, itemId, item.title(), item.amountKopecks());
    }

    @DeleteMapping("/{basketId}/items/{itemId}")
    public Basket deleteItem(@PathVariable UUID basketId, @PathVariable UUID itemId, HttpServletRequest request) {
        return baskets.deleteItem(userId(request), basketId, itemId);
    }

    @PutMapping("/{basketId}/open")
    public Basket open(@PathVariable UUID basketId, HttpServletRequest request) {
        return baskets.open(userId(request), basketId);
    }

    @PutMapping("/{basketId}/status")
    public Basket changeStatus(@PathVariable UUID basketId, @Valid @RequestBody ChangeStatus change,
                               HttpServletRequest request) {
        return baskets.changeStatus(userId(request), basketId, change.status());
    }

    @PutMapping("/{basketId}/transfers/{payerId}/sent")
    public Basket markTransferSent(@PathVariable UUID basketId, @PathVariable UUID payerId,
                                   HttpServletRequest request) {
        return baskets.changeTransferMark(userId(request), basketId, payerId, CollectionTransfers.Status.SENT, true);
    }

    @PutMapping("/{basketId}/transfers/{payerId}/received")
    public Basket confirmTransfer(@PathVariable UUID basketId, @PathVariable UUID payerId,
                                  HttpServletRequest request) {
        return baskets.changeTransferMark(userId(request), basketId, payerId, CollectionTransfers.Status.RECEIVED, true);
    }

    @DeleteMapping("/{basketId}/transfers/{payerId}/sent")
    public Basket removeTransferSentMark(@PathVariable UUID basketId, @PathVariable UUID payerId,
                                         HttpServletRequest request) {
        return baskets.changeTransferMark(userId(request), basketId, payerId, CollectionTransfers.Status.SENT, false);
    }

    @DeleteMapping("/{basketId}/transfers/{payerId}/received")
    public Basket removeTransferReceipt(@PathVariable UUID basketId, @PathVariable UUID payerId,
                                        HttpServletRequest request) {
        return baskets.changeTransferMark(userId(request), basketId, payerId, CollectionTransfers.Status.RECEIVED, false);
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
