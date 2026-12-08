package buytogether;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

import buytogether.ShareCalculator.Allocation;
import buytogether.ShareCalculator.Item;

public final class PaidBasket {
    private static final ShareCalculator CALCULATOR = new ShareCalculator();

    public record Transfer(String fromParticipantId, String toParticipantId, long amountKopecks) {}

    public record Addition(PaidBasket basket, List<Transfer> transfers) {
        public Addition {
            transfers = List.copyOf(transfers);
        }
    }

    private final List<Item> items;
    private final Allocation originalAllocation;
    private final Allocation allocation;

    private PaidBasket(List<Item> items, Allocation originalAllocation, Allocation allocation) {
        this.items = items;
        this.originalAllocation = originalAllocation;
        this.allocation = allocation;
    }

    public static PaidBasket settled(List<Item> items) {
        List<Item> snapshot = List.copyOf(items);
        Allocation allocation = CALCULATOR.calculate(snapshot);
        return new PaidBasket(snapshot, allocation, allocation);
    }

    public Allocation originalAllocation() {
        return originalAllocation;
    }

    public Allocation allocation() {
        return allocation;
    }

    public Addition addParticipant(String participantId, Set<String> itemIds) {
        if (participantId.isBlank() || itemIds.isEmpty()) {
            throw new IllegalArgumentException("Expected a participant ID and at least one item");
        }

        Set<String> remaining = new HashSet<>(Set.copyOf(itemIds));
        List<Item> updatedItems = new ArrayList<>();
        for (Item item : items) {
            if (remaining.remove(item.id())) {
                if (item.participantIds().contains(participantId)) {
                    throw new IllegalArgumentException("Participant is already on item: " + item.id());
                }
                List<String> participants = new ArrayList<>(item.participantIds());
                participants.add(participantId);
                updatedItems.add(new Item(item.id(), item.amountKopecks(), participants));
            } else {
                updatedItems.add(item);
            }
        }
        if (!remaining.isEmpty()) {
            throw new IllegalArgumentException("Unknown items: " + remaining);
        }

        Allocation updated = CALCULATOR.calculate(updatedItems);
        var refunds = new TreeMap<String, Long>();
        for (String itemId : itemIds) {
            var newShares = updated.byItem().get(itemId);
            allocation.byItem().get(itemId).forEach((recipient, oldShare) -> {
                long difference = oldShare - newShares.get(recipient);
                if (difference > 0) {
                    refunds.merge(recipient, difference, Math::addExact);
                }
            });
        }

        List<Transfer> transfers = refunds.entrySet().stream()
                .map(entry -> new Transfer(participantId, entry.getKey(), entry.getValue()))
                .toList();
        return new Addition(
                new PaidBasket(List.copyOf(updatedItems), originalAllocation, updated),
                transfers);
    }
}
