package buytogether;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import buytogether.PaidBasket.Transfer;
import buytogether.ShareCalculator.Allocation;
import buytogether.ShareCalculator.Item;

public final class BasketStore {
    public enum Status { PENDING, CONFIRMED }

    public record Version(int number, Allocation allocation) {}
    public record Compensation(String id, Transfer transfer, Status status) {}
    public record Snapshot(List<Version> versions, List<Compensation> compensations) {
        public Snapshot {
            versions = List.copyOf(versions);
            compensations = List.copyOf(compensations);
        }
    }

    private final Storage storage;

    public BasketStore(Path file) {
        this(new FileStorage(file.toAbsolutePath().normalize()));
    }

    BasketStore(Storage storage) {
        this.storage = storage;
    }

    public Snapshot create(List<Item> items) throws IOException {
        return storage.locked(() -> {
            if (storage.exists()) {
                throw new IllegalStateException("Basket already exists");
            }
            Properties data = new Properties();
            data.setProperty("format", "1");
            data.setProperty("version", "0");
            List<Item> initialItems = List.copyOf(items);
            data.setProperty("items", Integer.toString(initialItems.size()));
            for (int index = 0; index < initialItems.size(); index++) {
                Item item = initialItems.get(index);
                String key = "item." + index + ".";
                data.setProperty(key + "id", item.id());
                data.setProperty(key + "amount", Long.toString(item.amountKopecks()));
                writeList(data, key + "participants", item.participantIds());
            }
            return save(data);
        });
    }

    public Snapshot load() throws IOException {
        return storage.locked(() -> replay(storage.read()));
    }

    public Snapshot addParticipant(String participantId, Set<String> itemIds) throws IOException {
        return storage.locked(() -> {
            Properties data = storage.read();
            int version = Math.incrementExact(number(data, "version"));
            String key = "addition." + version + ".";
            data.setProperty("version", Integer.toString(version));
            data.setProperty(key + "participant", participantId);
            writeList(data, key + "items", itemIds.stream().sorted().toList());
            return save(data);
        });
    }

    public Snapshot confirm(String compensationId) throws IOException {
        return storage.locked(() -> {
            Properties data = storage.read();
            Snapshot snapshot = replay(data);
            Compensation compensation = snapshot.compensations().stream()
                    .filter(entry -> entry.id().equals(compensationId))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unknown compensation: " + compensationId));
            if (compensation.status() == Status.CONFIRMED) {
                return snapshot;
            }
            data.setProperty("confirmed." + compensationId, "true");
            return save(data);
        });
    }

    private static Snapshot replay(Properties data) {
        List<Item> items = new ArrayList<>();
        int count = number(data, "items");
        for (int index = 0; index < count; index++) {
            String key = "item." + index + ".";
            items.add(new Item(data.getProperty(key + "id"),
                    Long.parseLong(data.getProperty(key + "amount")),
                    readList(data, key + "participants")));
        }

        PaidBasket basket = PaidBasket.settled(items);
        List<Version> versions = new ArrayList<>();
        List<Compensation> compensations = new ArrayList<>();
        versions.add(new Version(0, basket.allocation()));
        int finalVersion = number(data, "version");
        for (int version = 1; version <= finalVersion; version++) {
            String key = "addition." + version + ".";
            var addition = basket.addParticipant(data.getProperty(key + "participant"),
                    Set.copyOf(readList(data, key + "items")));
            basket = addition.basket();
            versions.add(new Version(version, basket.allocation()));
            for (Transfer transfer : addition.transfers()) {
                String id = version + ":" + transfer.toParticipantId();
                Status status = Boolean.parseBoolean(data.getProperty("confirmed." + id))
                        ? Status.CONFIRMED : Status.PENDING;
                compensations.add(new Compensation(id, transfer, status));
            }
        }
        return new Snapshot(versions, compensations);
    }

    private static int number(Properties data, String key) {
        return Integer.parseInt(data.getProperty(key));
    }

    private static void writeList(Properties data, String key, List<String> values) {
        data.setProperty(key, Integer.toString(values.size()));
        for (int index = 0; index < values.size(); index++) {
            data.setProperty(key + "." + index, values.get(index));
        }
    }

    private static List<String> readList(Properties data, String key) {
        int count = number(data, key);
        List<String> values = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            values.add(data.getProperty(key + "." + index));
        }
        return values;
    }

    private Snapshot save(Properties data) throws IOException {
        Snapshot snapshot = replay(data);
        storage.write(data);
        return snapshot;
    }

    interface Storage {
        boolean exists() throws IOException;
        Properties read() throws IOException;
        void write(Properties data) throws IOException;
        <T> T locked(Operation<T> operation) throws IOException;
    }

    private record FileStorage(Path file) implements Storage {
        @Override
        public boolean exists() {
            return Files.exists(file);
        }

        @Override
        public Properties read() throws IOException {
            Properties data = new Properties();
            try (var input = Files.newInputStream(file)) {
                data.load(input);
            }
            if (!"1".equals(data.getProperty("format"))) {
                throw new IOException("Unsupported basket file format");
            }
            return data;
        }

        @Override
        public void write(Properties data) throws IOException {
            Path temporary = Files.createTempFile(file.getParent(), "basket-", ".tmp");
            try {
                try (var output = Files.newOutputStream(temporary)) {
                    data.store(output, null);
                }
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        }

        @Override
        public <T> T locked(Operation<T> operation) throws IOException {
            synchronized (FileStorage.class) {
                Path lockFile = file.resolveSibling(file.getFileName() + ".lock");
                try (var channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                     var lock = channel.lock()) {
                    return operation.run();
                }
            }
        }
    }

    @FunctionalInterface
    interface Operation<T> {
        T run() throws IOException;
    }
}
