package buytogether;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("postgres")
public class CollectionBasketService {
    enum Status { DRAFT, OPEN }

    public record Summary(UUID id, String title, Status status, boolean organizer) {}
    public record Item(UUID id, String title, long amountKopecks, int participantCount,
                       boolean joined, List<UUID> participantIds) {}
    public record Basket(Summary basket, UUID inviteCode, List<Item> items) {}

    private record Row(UUID id, UUID organizerId, UUID inviteCode, String title, Status status) {
        Summary summary(UUID userId) {
            return new Summary(id, title, status, organizerId.equals(userId));
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public CollectionBasketService(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    public List<Summary> list(UUID userId) {
        return jdbc.query("""
                SELECT b.id, b.title, b.status, b.organizer_id = m.user_id AS organizer
                FROM collection_basket b
                JOIN collection_basket_member m ON m.basket_id = b.id
                WHERE m.user_id = ?
                ORDER BY b.title, b.id
                """, (row, index) -> new Summary(row.getObject("id", UUID.class), row.getString("title"),
                Status.valueOf(row.getString("status")), row.getBoolean("organizer")), userId);
    }

    public Basket create(UUID userId, String title) {
        return transactions.execute(status -> {
            Row row = new Row(UUID.randomUUID(), userId, UUID.randomUUID(), title.strip(), Status.DRAFT);
            jdbc.update("""
                    INSERT INTO collection_basket (id, organizer_id, invite_code, title, status)
                    VALUES (?, ?, ?, ?, 'DRAFT')
                    """, row.id(), userId, row.inviteCode(), row.title());
            addMember(row.id(), userId);
            return view(row, userId);
        });
    }

    public Basket load(UUID userId, UUID id) {
        return transactions.execute(status -> {
            Row row = lock(id);
            requireMember(row, userId);
            return view(row, userId);
        });
    }

    public Basket addItem(UUID userId, UUID id, String title, long amountKopecks) {
        return transactions.execute(status -> {
            Row row = lock(id);
            requireOrganizer(row, userId);
            requireStatus(row, Status.DRAFT);
            jdbc.update("""
                    INSERT INTO collection_basket_item (basket_id, id, title, amount_kopecks)
                    VALUES (?, ?, ?, ?)
                    """, id, UUID.randomUUID(), title.strip(), amountKopecks);
            return view(row, userId);
        });
    }

    public Basket open(UUID userId, UUID id) {
        return transactions.execute(status -> {
            Row row = lock(id);
            requireOrganizer(row, userId);
            if (row.status() == Status.OPEN) {
                return view(row, userId);
            }
            if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM collection_basket_item WHERE basket_id = ?)
                    """, Boolean.class, id))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Add at least one item before opening");
            }
            jdbc.update("UPDATE collection_basket SET status = 'OPEN' WHERE id = ?", id);
            return view(new Row(id, row.organizerId(), row.inviteCode(), row.title(), Status.OPEN), userId);
        });
    }

    public Basket previewInvitation(UUID userId, UUID inviteCode) {
        return transactions.execute(status -> view(lockOpenInvitation(inviteCode), userId));
    }

    public Basket join(UUID userId, UUID inviteCode) {
        return transactions.execute(status -> {
            Row row = lockOpenInvitation(inviteCode);
            addMember(row.id(), userId);
            return view(row, userId);
        });
    }

    private Row lockOpenInvitation(UUID inviteCode) {
        Row row = findAndLock("invite_code", inviteCode);
        if (row.status() != Status.OPEN) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation not found");
        }
        return row;
    }

    public Basket setParticipation(UUID userId, UUID id, UUID itemId, boolean participating) {
        return transactions.execute(status -> {
            Row row = lock(id);
            requireMember(row, userId);
            requireStatus(row, Status.OPEN);
            requireItem(id, itemId);
            if (participating) {
                jdbc.update("""
                        INSERT INTO collection_item_participant (basket_id, item_id, user_id)
                        VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                        """, id, itemId, userId);
            } else {
                removeParticipant(id, itemId, userId);
            }
            return view(row, userId);
        });
    }

    public Basket removeParticipant(UUID organizerId, UUID id, UUID itemId, UUID participantId) {
        return transactions.execute(status -> {
            Row row = lock(id);
            requireOrganizer(row, organizerId);
            requireStatus(row, Status.OPEN);
            requireItem(id, itemId);
            removeParticipant(id, itemId, participantId);
            return view(row, organizerId);
        });
    }

    private void addMember(UUID basketId, UUID userId) {
        jdbc.update("""
                INSERT INTO collection_basket_member (basket_id, user_id)
                VALUES (?, ?) ON CONFLICT DO NOTHING
                """, basketId, userId);
    }

    private void removeParticipant(UUID basketId, UUID itemId, UUID userId) {
        jdbc.update("""
                DELETE FROM collection_item_participant
                WHERE basket_id = ? AND item_id = ? AND user_id = ?
                """, basketId, itemId, userId);
    }

    private Row lock(UUID id) {
        return findAndLock("id", id);
    }

    private Row findAndLock(String column, UUID value) {
        return jdbc.query("""
                SELECT id, organizer_id, invite_code, title, status
                FROM collection_basket WHERE %s = ? FOR UPDATE
                """.formatted(column), (row, index) -> new Row(row.getObject("id", UUID.class),
                row.getObject("organizer_id", UUID.class), row.getObject("invite_code", UUID.class),
                row.getString("title"), Status.valueOf(row.getString("status"))), value)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Basket not found"));
    }

    private void requireMember(Row row, UUID userId) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM collection_basket_member WHERE basket_id = ? AND user_id = ?)
                """, Boolean.class, row.id(), userId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Basket not found");
        }
    }

    private void requireOrganizer(Row row, UUID userId) {
        requireMember(row, userId);
        if (!row.organizerId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the organizer can change this basket");
        }
    }

    private static void requireStatus(Row row, Status expected) {
        if (row.status() != expected) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Basket must be " + expected);
        }
    }

    private void requireItem(UUID id, UUID itemId) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM collection_basket_item WHERE basket_id = ? AND id = ?)
                """, Boolean.class, id, itemId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Item not found");
        }
    }

    private Basket view(Row row, UUID userId) {
        Summary summary = row.summary(userId);
        var participants = new HashMap<UUID, List<UUID>>();
        jdbc.query("""
                SELECT item_id, user_id FROM collection_item_participant
                WHERE basket_id = ? ORDER BY user_id
                """, result -> {
            UUID itemId = result.getObject("item_id", UUID.class);
            participants.computeIfAbsent(itemId, key -> new ArrayList<>())
                    .add(result.getObject("user_id", UUID.class));
        }, row.id());

        List<Item> items = jdbc.query("""
                SELECT id, title, amount_kopecks
                FROM collection_basket_item WHERE basket_id = ? ORDER BY title, id
                """, (result, index) -> {
            UUID itemId = result.getObject("id", UUID.class);
            List<UUID> members = participants.getOrDefault(itemId, List.of());
            return new Item(itemId, result.getString("title"), result.getLong("amount_kopecks"),
                    members.size(), members.contains(userId),
                    summary.organizer() ? List.copyOf(members) : List.of());
        }, row.id());
        return new Basket(summary, summary.organizer() && row.status() == Status.OPEN ? row.inviteCode() : null, items);
    }
}
