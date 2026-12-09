package buytogether;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.zip.GZIPOutputStream;

import ch.qos.logback.core.rolling.RollingPolicyBase;
import ch.qos.logback.core.rolling.RolloverFailure;

public final class TimestampedLogRollingPolicy extends RollingPolicyBase {
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss.SSSSSSSSS'Z'").withZone(ZoneOffset.UTC);

    @Override
    public String getActiveFileName() {
        return getParentsRawFileProperty();
    }

    @Override
    public void rollover() throws RolloverFailure {
        Path active = Path.of(getActiveFileName());
        String name = active.getFileName().toString().replaceFirst("\\.log$", "");
        Path rotated = active.resolveSibling(name + "-" + TIMESTAMP.format(Instant.now()) + ".log");
        try {
            Files.move(active, rotated);
        } catch (IOException exception) {
            throw new RolloverFailure("Cannot rotate " + active, exception);
        }

        try {
            compress(rotated);
        } catch (IOException exception) {
            addWarn("Cannot complete gzip rotation for " + rotated, exception);
        }
    }

    private static void compress(Path rotated) throws IOException {
        Path archive = rotated.resolveSibling(rotated.getFileName() + ".gz");
        Path temporary = Files.createTempFile(rotated.toAbsolutePath().getParent(), "log-", ".tmp");
        try {
            try (var gzip = new GZIPOutputStream(Files.newOutputStream(temporary))) {
                Files.copy(rotated, gzip);
            }
            Files.move(temporary, archive);
            Files.delete(rotated);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
