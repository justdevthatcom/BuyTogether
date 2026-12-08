package buytogether;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class ShareCalculator {
    public record Item(String id, long amountKopecks, List<String> participantIds) {
        public Item {
            if (id.isBlank() || amountKopecks < 0) {
                throw new IllegalArgumentException("Expected an item ID and a non-negative amount");
            }
            participantIds = List.copyOf(participantIds);
            if (participantIds.isEmpty()
                    || participantIds.stream().anyMatch(String::isBlank)
                    || new HashSet<>(participantIds).size() != participantIds.size()) {
                throw new IllegalArgumentException("Expected distinct, non-blank participant IDs");
            }
        }
    }

    public record Allocation(Map<String, Map<String, Long>> byItem,
                             Map<String, Long> byParticipant,
                             long totalKopecks) {}

    public Allocation calculate(List<Item> items) {
        Map<String, Map<String, Long>> byItem = new TreeMap<>();
        Map<String, Long> byParticipant = new TreeMap<>();
        long totalKopecks = 0;

        for (Item item : items) {
            if (byItem.containsKey(item.id())) {
                throw new IllegalArgumentException("Duplicate item: " + item.id());
            }
            List<String> participants = new ArrayList<>(item.participantIds());
            Collections.sort(participants);
            long baseShare = item.amountKopecks() / participants.size();
            long remainder = item.amountKopecks() % participants.size();

            Map<String, Long> shares = new TreeMap<>();
            for (int index = 0; index < participants.size(); index++) {
                String participant = participants.get(index);
                long share = baseShare + (index < remainder ? 1 : 0);
                shares.put(participant, share);
                byParticipant.merge(participant, share, Math::addExact);
            }
            byItem.put(item.id(), Map.copyOf(shares));
            totalKopecks = Math.addExact(totalKopecks, item.amountKopecks());
        }

        return new Allocation(Map.copyOf(byItem), Map.copyOf(byParticipant), totalKopecks);
    }
}
