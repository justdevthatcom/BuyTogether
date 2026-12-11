package buytogether;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    private static final ShareCalculator CALCULATOR = new ShareCalculator();

    public enum Status {
        DRAFT, OPEN, REGISTRATION_CLOSED, PAID, COMPLETED;

        Status next() {
            return switch (this) {
                case DRAFT -> OPEN;
                case OPEN -> REGISTRATION_CLOSED;
                case REGISTRATION_CLOSED -> PAID;
                case PAID -> COMPLETED;
                case COMPLETED -> null;
            };
        }
    }

    public record Summary(UUID id, String title, Status status, boolean organizer, String iconPng) {}
    public record Item(UUID id, String title, long amountKopecks, int participantCount,
                       boolean joined, List<UUID> participantIds, Long myShareKopecks) {}
    public record MemberShare(UUID userId, long amountKopecks) {}
    public record Basket(Summary basket, UUID inviteCode, List<Item> items,
                         long myTotalKopecks, List<MemberShare> participantShares, Status nextStatus,
                         Map<UUID, String> participantNames, List<CollectionTransfers.Transfer> transfers) {}

    private record Change(Basket basket, boolean changed) {}

    private record Line(UUID id, String title, long amountKopecks, List<UUID> members) {}

    private record Row(UUID id, UUID organizerId, UUID inviteCode, String title, Status status, byte[] icon) {
        Summary summary(UUID userId) {
            return new Summary(id, title, status, organizerId.equals(userId), BasketIcon.encode(icon));
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    private final CollectionBasketEvents events;

    private final CollectionTransfers transfers;

    public CollectionBasketService(JdbcTemplate jdbc, TransactionTemplate transactions,
                                   CollectionBasketEvents events, CollectionTransfers transfers) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.events = events;
        this.transfers = transfers;
    }

    public List<Summary> list(UUID userId) {
        return jdbc.query("""
                SELECT b.id, b.title, b.status, b.organizer_id = m.user_id AS organizer, b.icon_png
                FROM collection_basket b
                JOIN collection_basket_member m ON m.basket_id = b.id
                WHERE m.user_id = ?
                ORDER BY b.created_at DESC NULLS LAST, b.title, b.id
                """, (row, index) -> new Summary(row.getObject("id", UUID.class), row.getString("title"),
                Status.valueOf(row.getString("status")), row.getBoolean("organizer"),
                BasketIcon.encode(row.getBytes("icon_png"))), userId);
    }

    public Basket create(UUID userId, String title, byte[] icon) {
        return transactions.execute(status -> {
            Row row = new Row(UUID.randomUUID(), userId, UUID.randomUUID(), title.strip(), Status.DRAFT, icon);
            jdbc.update("""
                    INSERT INTO collection_basket (id, organizer_id, invite_code, title, status, icon_png)
                    VALUES (?, ?, ?, ?, 'DRAFT', ?)
                    """, row.id(), userId, row.inviteCode(), row.title(), icon);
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
        UUID itemId = UUID.randomUUID();
        Basket result = transactions.execute(status -> {
            Row row = lock(id);
            requireOrganizer(row, userId);
            requireItemsEditable(row);
            jdbc.update("""
                    INSERT INTO collection_basket_item (basket_id, id, title, amount_kopecks)
                    VALUES (?, ?, ?, ?)
                    """, id, itemId, title.strip(), amountKopecks);
            return view(row, userId);
        });
        if (result.basket().status() == Status.OPEN) {
            events.itemAdded(id, itemId);
        }
        return result;
    }

    public Basket editItem(UUID userId, UUID id, UUID itemId, String title, long amountKopecks) {
        String itemTitle = title.strip();
        Change result = transactions.execute(status -> {
            Row row = lock(id);
            requireOrganizer(row, userId);
            requireItemsEditable(row);
            requireItem(id, itemId);
            int changed = jdbc.update("""
                    UPDATE collection_basket_item SET title = ?, amount_kopecks = ?
                    WHERE basket_id = ? AND id = ?
                    AND (title, amount_kopecks) IS DISTINCT FROM (?, ?)
                    """, itemTitle, amountKopecks, id, itemId, itemTitle, amountKopecks);
            return new Change(view(row, userId), changed > 0);
        });
        if (result.changed()) {
            events.itemUpdated(id, itemId);
        }
        return result.basket();
    }

    public Basket deleteItem(UUID userId, UUID id, UUID itemId) {
        return transactions.execute(status -> {
            Row row = lock(id);
            requireOrganizer(row, userId);
            requireItemsEditable(row);
            requireItem(id, itemId);
            jdbc.update("""
                    DELETE FROM collection_item_participant WHERE basket_id = ? AND item_id = ?
                    """, id, itemId);
            jdbc.update("DELETE FROM collection_basket_item WHERE basket_id = ? AND id = ?", id, itemId);
            return view(row, userId);
        });
    }

    public Basket open(UUID userId, UUID id) {
        return changeStatus(userId, id, Status.OPEN);
    }

    public Basket changeStatus(UUID userId, UUID id, Status target) {
        Change result = transactions.execute(status -> {
            Row row = lock(id);
            requireOrganizer(row, userId);
            if (row.status() == target) {
                return new Change(view(row, userId), false);
            }
            if (row.status().next() != target) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid basket status transition");
            }
            if (target == Status.OPEN && !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM collection_basket_item WHERE basket_id = ?)
                    """, Boolean.class, id))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Add at least one item before opening");
            }
            jdbc.update("UPDATE collection_basket SET status = ? WHERE id = ?", target.name(), id);
            Row updated = new Row(id, row.organizerId(), row.inviteCode(), row.title(), target, row.icon());
            if (target == Status.REGISTRATION_CLOSED) {
                transfers.create(id, row.organizerId(), view(row, userId).participantShares());
            }
            return new Change(view(updated, userId), true);
        });
        if (result.changed()) events.statusUpdated(id);
        return result.basket();
    }

    public Basket changeTransferMark(UUID userId, UUID id, UUID payerId,
                                     CollectionTransfers.Status mark, boolean add) {
        Change result = transactions.execute(status -> {
            Row row = lock(id);
            requireMember(row, userId);
            boolean changed = transfers.changeMark(id, payerId, userId, mark, add);
            return new Change(view(row, userId), changed);
        });
        if (result.changed()) events.transfersUpdated(id);
        return result.basket();
    }

    public Basket previewInvitation(UUID userId, UUID inviteCode) {
        return transactions.execute(status -> view(lockOpenInvitation(inviteCode), userId));
    }

    public Basket join(UUID userId, UUID inviteCode) {
        Change result = transactions.execute(status -> {
            Row row = lockOpenInvitation(inviteCode);
            int inserted = addMember(row.id(), userId);
            return new Change(view(row, userId), inserted > 0);
        });
        if (result.changed()) {
            events.memberJoined(result.basket().basket().id());
        }
        return result.basket();
    }

    private Row lockOpenInvitation(UUID inviteCode) {
        Row row = findAndLock("invite_code", inviteCode);
        if (row.status() != Status.OPEN) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation not found");
        }
        return row;
    }

    public Basket setParticipation(UUID userId, UUID id, UUID itemId, boolean participating) {
        Change result = transactions.execute(status -> {
            Row row = lock(id);
            requireMember(row, userId);
            requireStatus(row, Status.OPEN);
            requireItem(id, itemId);
            int changed;
            if (participating) {
                changed = jdbc.update("""
                        INSERT INTO collection_item_participant (basket_id, item_id, user_id)
                        VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                        """, id, itemId, userId);
            } else {
                changed = deleteParticipation(id, itemId, userId);
            }
            return new Change(view(row, userId), changed > 0);
        });
        if (result.changed()) {
            if (participating) events.participantJoined(id, itemId);
            else events.participantLeft(id, itemId);
        }
        return result.basket();
    }

    public void verifyEventAccess(UUID userId, UUID id) {
        transactions.executeWithoutResult(status -> requireMember(lock(id), userId));
    }

    public Basket removeParticipant(UUID organizerId, UUID id, UUID itemId, UUID participantId) {
        Change result = transactions.execute(status -> {
            Row row = lock(id);
            requireOrganizer(row, organizerId);
            requireStatus(row, Status.OPEN);
            requireItem(id, itemId);
            int deleted = deleteParticipation(id, itemId, participantId);
            return new Change(view(row, organizerId), deleted > 0);
        });
        if (result.changed()) {
            events.participantLeft(id, itemId);
        }
        return result.basket();
    }

    private int addMember(UUID basketId, UUID userId) {
        return jdbc.update("""
                INSERT INTO collection_basket_member (basket_id, user_id)
                VALUES (?, ?) ON CONFLICT DO NOTHING
                """, basketId, userId);
    }

    private int deleteParticipation(UUID basketId, UUID itemId, UUID userId) {
        return jdbc.update("""
                DELETE FROM collection_item_participant
                WHERE basket_id = ? AND item_id = ? AND user_id = ?
                """, basketId, itemId, userId);
    }

    private Row lock(UUID id) {
        return findAndLock("id", id);
    }

    private Row findAndLock(String column, UUID value) {
        return jdbc.query("""
                SELECT id, organizer_id, invite_code, title, status, icon_png
                FROM collection_basket WHERE %s = ? FOR UPDATE
                """.formatted(column), (row, index) -> new Row(row.getObject("id", UUID.class),
                row.getObject("organizer_id", UUID.class), row.getObject("invite_code", UUID.class),
                row.getString("title"), Status.valueOf(row.getString("status")), row.getBytes("icon_png")), value)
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

    private static void requireItemsEditable(Row row) {
        if (row.status() != Status.DRAFT && row.status() != Status.OPEN) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Registration is closed");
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
        var participantNames = new HashMap<UUID, String>();
        jdbc.query("""
                SELECT p.item_id, p.user_id, u.display_name
                FROM collection_item_participant p JOIN app_user u ON u.id = p.user_id
                WHERE p.basket_id = ? ORDER BY p.user_id
                """, result -> {
            UUID itemId = result.getObject("item_id", UUID.class);
            UUID participant = result.getObject("user_id", UUID.class);
            participants.computeIfAbsent(itemId, key -> new ArrayList<>()).add(participant);
            String name = result.getString("display_name");
            if (summary.organizer() && name != null && !name.isBlank()) {
                participantNames.put(participant, name);
            }
        }, row.id());

        List<Line> lines = jdbc.query("""
                SELECT id, title, amount_kopecks
                FROM collection_basket_item WHERE basket_id = ? ORDER BY title, id
                """, (result, index) -> {
            UUID itemId = result.getObject("id", UUID.class);
            return new Line(itemId, result.getString("title"), result.getLong("amount_kopecks"),
                    List.copyOf(participants.getOrDefault(itemId, List.of())));
        }, row.id());

        ShareCalculator.Allocation allocation = calculateShares(lines);
        String viewer = userId.toString();
        List<Item> items = lines.stream().map(line -> {
            Long myShare = allocation.byItem().getOrDefault(line.id().toString(), Map.of()).get(viewer);
            return new Item(line.id(), line.title(), line.amountKopecks(), line.members().size(),
                    myShare != null, summary.organizer() ? line.members() : List.of(), myShare);
        }).toList();

        List<MemberShare> totals = summary.organizer() ? allocation.byParticipant().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new MemberShare(UUID.fromString(entry.getKey()), entry.getValue()))
                .toList() : List.of();
        UUID inviteCode = summary.organizer() && row.status() == Status.OPEN ? row.inviteCode() : null;
        Status nextStatus = summary.organizer() ? row.status().next() : null;
        return new Basket(summary, inviteCode, items, allocation.byParticipant().getOrDefault(viewer, 0L),
                totals, nextStatus, Map.copyOf(participantNames), transfers.list(row.id(), userId));
    }

    private static ShareCalculator.Allocation calculateShares(List<Line> lines) {
        try {
            return CALCULATOR.calculate(lines.stream()
                    .filter(line -> !line.members().isEmpty())
                    .map(line -> new ShareCalculator.Item(line.id().toString(), line.amountKopecks(),
                            line.members().stream().map(UUID::toString).toList()))
                    .toList());
        } catch (ArithmeticException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Total amount is out of range", exception);
        }
    }
}
