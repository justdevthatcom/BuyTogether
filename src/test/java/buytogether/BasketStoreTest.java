package buytogether;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.util.List;
import java.util.Set;

import buytogether.BasketStore.Status;
import buytogether.PaidBasket.Transfer;
import buytogether.ShareCalculator.Item;

public final class BasketStoreTest {
    @Test
    void restoresVersionsAndConfirmations(@TempDir Path directory) throws Exception {
        String file = directory.resolve("basket.properties").toString();
        main(new String[] {file, "write"});
        main(new String[] {file, "read"});
    }

    public static void main(String[] args) throws Exception {
        Path file = Path.of(args[0]);
        BasketStore store = new BasketStore(file);
        if (args[1].equals("write")) {
            store.create(List.of(
                    new Item("coffee", 120_000, List.of("anna", "boris")),
                    new Item("tea", 90_000, List.of("boris", "vera"))
            ));
            store.addParticipant("dima", Set.of("coffee"));
            store.confirm("1:anna");
            return;
        }

        var saved = store.load();
        expect(2, saved.versions().size());
        expect(60_000L, saved.versions().get(0).allocation().byParticipant().get("anna"));
        expect(40_000L, saved.versions().get(1).allocation().byParticipant().get("anna"));
        expect(new Transfer("dima", "anna", 20_000), saved.compensations().get(0).transfer());
        expect(Status.CONFIRMED, saved.compensations().get(0).status());
        expect(Status.PENDING, saved.compensations().get(1).status());
        expect(saved, store.confirm("1:anna"));

        try {
            store.addParticipant("dima", Set.of("coffee"));
            throw new AssertionError("Expected duplicate participation to be rejected");
        } catch (IllegalArgumentException expected) {
            expect(saved, store.load());
        }

        var updated = store.addParticipant("lena", Set.of("coffee", "tea"));
        expect(3, updated.versions().size());
        expect(saved.versions(), updated.versions().subList(0, 2));
        expect(saved.compensations(), updated.compensations().subList(0, 2));
        expect(new Transfer("lena", "boris", 25_000), updated.compensations().get(3).transfer());
        expect(updated, new BasketStore(file).load());
        Files.delete(file);
        Files.delete(file.resolveSibling(file.getFileName() + ".lock"));
        System.out.println("BasketStore checks passed");
    }

    private static void expect(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
