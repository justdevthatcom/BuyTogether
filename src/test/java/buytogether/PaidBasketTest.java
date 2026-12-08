package buytogether;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import buytogether.PaidBasket.Transfer;
import buytogether.ShareCalculator.Item;

public final class PaidBasketTest {
    @Test
    void calculatesCompensationsForLateParticipants() {
        main(new String[0]);
    }

    public static void main(String[] args) {
        var basket = PaidBasket.settled(List.of(
                new Item("coffee", 120_000, List.of("anna", "boris")),
                new Item("tea", 90_000, List.of("boris", "vera"))
        ));

        var dima = basket.addParticipant("dima", Set.of("coffee"));
        expect(List.of(new Transfer("dima", "anna", 20_000),
                new Transfer("dima", "boris", 20_000)), dima.transfers());
        expect(Map.of("anna", 40_000L, "boris", 85_000L, "dima", 40_000L, "vera", 45_000L),
                dima.basket().allocation().byParticipant());
        expect(basket.allocation().byItem().get("tea"),
                dima.basket().allocation().byItem().get("tea"));
        expect(basket.allocation(), dima.basket().originalAllocation());

        var lena = dima.basket().addParticipant("lena", Set.of("tea", "coffee"));
        expect(List.of(new Transfer("lena", "anna", 10_000),
                new Transfer("lena", "boris", 25_000),
                new Transfer("lena", "dima", 10_000),
                new Transfer("lena", "vera", 15_000)), lena.transfers());
        expect(basket.allocation(), lena.basket().originalAllocation());
        expect(210_000L, lena.basket().allocation().totalKopecks());

        var penny = PaidBasket.settled(List.of(new Item("penny", 1, List.of("boris"))));
        expect(List.of(new Transfer("anna", "boris", 1)),
                penny.addParticipant("anna", Set.of("penny")).transfers());
        expect(List.of(), penny.addParticipant("vera", Set.of("penny")).transfers());

        expectRejection(() -> dima.basket().addParticipant("dima", Set.of("coffee")));
        expectRejection(() -> basket.addParticipant("dima", Set.of("coffee", "unknown")));
        expectRejection(() -> basket.addParticipant("dima", Set.of()));
        System.out.println("PaidBasket checks passed");
    }

    private static void expect(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }

    private static void expectRejection(Runnable operation) {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected IllegalArgumentException");
    }
}
