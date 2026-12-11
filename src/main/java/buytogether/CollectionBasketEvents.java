package buytogether;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpSession;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
@Profile("postgres")
public class CollectionBasketEvents {
    private record Listener(SseEmitter emitter, HttpSession session) {}

    private final ConcurrentHashMap<UUID, Set<Listener>> subscriptions = new ConcurrentHashMap<>();

    public SseEmitter subscribe(UUID basketId, HttpSession session) throws IOException {
        var emitter = new SseEmitter(60_000L);
        var listener = new Listener(emitter, session);
        emitter.send(SseEmitter.event().comment("connected"));
        emitter.onCompletion(() -> remove(basketId, listener));
        emitter.onError(error -> remove(basketId, listener));
        emitter.onTimeout(() -> {
            remove(basketId, listener);
            emitter.complete();
        });
        subscriptions.compute(basketId, (id, current) -> {
            Set<Listener> listeners = current == null ? ConcurrentHashMap.newKeySet() : current;
            listeners.add(listener);
            return listeners;
        });
        return emitter;
    }

    public void participantJoined(UUID basketId, UUID itemId) {
        publish(basketId, itemId, "participant-joined");
    }

    public void participantLeft(UUID basketId, UUID itemId) {
        publish(basketId, itemId, "participant-left");
    }

    public void memberJoined(UUID basketId) {
        publish(basketId, basketId, "member-joined");
    }

    public void itemAdded(UUID basketId, UUID itemId) {
        publish(basketId, itemId, "item-added");
    }

    public void itemUpdated(UUID basketId, UUID itemId) {
        publish(basketId, itemId, "item-updated");
    }

    public void statusUpdated(UUID basketId) {
        publish(basketId, basketId, "status-updated");
    }

    public void transfersUpdated(UUID basketId) {
        publish(basketId, basketId, "transfers-updated");
    }

    private void publish(UUID basketId, UUID subjectId, String eventName) {
        for (Listener listener : subscriptions.getOrDefault(basketId, Set.of())) {
            if (!sessionActive(listener.session())) {
                remove(basketId, listener);
                listener.emitter().complete();
                continue;
            }
            try {
                listener.emitter().send(SseEmitter.event().name(eventName).data(subjectId.toString()));
            } catch (IOException | IllegalStateException exception) {
                remove(basketId, listener);
            }
        }
    }

    private static boolean sessionActive(HttpSession session) {
        try {
            session.getCreationTime();
            return true;
        } catch (IllegalStateException exception) {
            return false;
        }
    }

    private void remove(UUID basketId, Listener listener) {
        subscriptions.computeIfPresent(basketId, (id, listeners) -> {
            listeners.remove(listener);
            return listeners.isEmpty() ? null : listeners;
        });
    }
}
