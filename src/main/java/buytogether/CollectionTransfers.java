package buytogether;

import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@Profile("postgres")
public class CollectionTransfers {
    public enum Status { PENDING, SENT, RECEIVED }

    public record Transfer(UUID payerId, UUID recipientId, long amountKopecks, Status status,
                           String payerName, String recipientName) {}

    private final JdbcTemplate jdbc;

    public CollectionTransfers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void create(UUID basketId, UUID organizerId, List<CollectionBasketService.MemberShare> shares) {
        for (var share : shares) {
            if (share.userId().equals(organizerId) || share.amountKopecks() == 0) continue;
            jdbc.update("""
                    INSERT INTO collection_transfer (basket_id, payer_id, recipient_id, amount_kopecks, status)
                    VALUES (?, ?, ?, ?, 'PENDING')
                    """, basketId, share.userId(), organizerId, share.amountKopecks());
        }
    }

    List<Transfer> list(UUID basketId, UUID viewer) {
        return jdbc.query("""
                SELECT t.payer_id, t.recipient_id, t.amount_kopecks, t.status,
                       payer.display_name AS payer_name, recipient.display_name AS recipient_name
                FROM collection_transfer t
                JOIN app_user payer ON payer.id = t.payer_id
                JOIN app_user recipient ON recipient.id = t.recipient_id
                WHERE t.basket_id = ? AND (t.payer_id = ? OR t.recipient_id = ?)
                ORDER BY t.payer_id
                """, (row, index) -> new Transfer(row.getObject("payer_id", UUID.class),
                row.getObject("recipient_id", UUID.class), row.getLong("amount_kopecks"),
                Status.valueOf(row.getString("status")), row.getString("payer_name"),
                row.getString("recipient_name")), basketId, viewer, viewer);
    }

    boolean changeMark(UUID basketId, UUID payerId, UUID viewer, Status mark, boolean add) {
        Transfer transfer = list(basketId, viewer).stream()
                .filter(row -> row.payerId().equals(payerId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transfer not found"));
        UUID authorized = mark == Status.SENT ? transfer.payerId() : transfer.recipientId();
        if (!viewer.equals(authorized)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the transfer party can do this");
        }
        Status current = transfer.status();
        Status target;
        if (add) {
            if (current == mark || (mark == Status.SENT && current == Status.RECEIVED)) {
                return false;
            }
            if (mark == Status.RECEIVED && current != Status.SENT) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The sender has not marked the transfer as sent");
            }
            target = mark;
        } else {
            if (mark == Status.SENT && current == Status.RECEIVED) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The recipient must remove the receipt first");
            }
            if (current != mark) {
                return false;
            }
            target = mark == Status.SENT ? Status.PENDING : Status.SENT;
        }
        jdbc.update("UPDATE collection_transfer SET status = ? WHERE basket_id = ? AND payer_id = ?",
                target.name(), basketId, payerId);
        return true;
    }
}
