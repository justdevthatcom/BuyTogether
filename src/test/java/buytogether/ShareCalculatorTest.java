package buytogether;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import buytogether.ShareCalculator.Item;

public final class ShareCalculatorTest {
    @Test
    void splitsItemsAndRoundsKopecks() {
        main(new String[0]);
    }

    public static void main(String[] args) {
        var calculator = new ShareCalculator();

        var basket = calculator.calculate(List.of(
                new Item("coffee", 120_000, List.of("anna", "boris")),
                new Item("tea", 90_000, List.of("boris", "vera"))
        ));
        expect(Map.of("anna", 60_000L, "boris", 105_000L, "vera", 45_000L),
                basket.byParticipant());
        expect(210_000L, basket.totalKopecks());

        var withDima = calculator.calculate(List.of(
                new Item("coffee", 120_000, List.of("anna", "boris", "dima")),
                new Item("tea", 90_000, List.of("boris", "vera"))
        ));
        expect(Map.of("anna", 40_000L, "boris", 40_000L, "dima", 40_000L),
                withDima.byItem().get("coffee"));
        expect(basket.byItem().get("tea"), withDima.byItem().get("tea"));

        var rounded = calculator.calculate(List.of(
                new Item("odd", 100, List.of("vera", "boris", "anna"))
        ));
        expect(Map.of("anna", 34L, "boris", 33L, "vera", 33L), rounded.byParticipant());

        expectRejection(() -> new Item("empty", 100, List.of()));
        expectRejection(() -> new Item("duplicate", 100, List.of("anna", "anna")));
        expectRejection(() -> calculator.calculate(List.of(
                new Item("coffee", 100, List.of("anna")),
                new Item("coffee", 200, List.of("boris"))
        )));
        System.out.println("ShareCalculator checks passed");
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
