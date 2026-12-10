package buytogether;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class BasketIcon {
    private static final int SIZE = 64;
    static final int MAX_BYTES = 18_000;
    static final int MAX_BASE64_LENGTH = 24_000;

    private BasketIcon() {}

    static byte[] read(String base64) {
        if (base64 == null) return null;
        try {
            byte[] data = Base64.getDecoder().decode(base64);
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
                var png = ImageIO.getImageReadersByFormatName("png").next();
                try {
                    png.setInput(input, true, true);
                    if (png.getWidth(0) != SIZE || png.getHeight(0) != SIZE) {
                        throw invalidIcon();
                    }
                    return normalize(png.read(0));
                } finally {
                    png.dispose();
                }
            }
        } catch (IOException | IllegalArgumentException exception) {
            throw invalidIcon();
        }
    }

    private static byte[] normalize(BufferedImage source) throws IOException {
        var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        var bytes = new ByteArrayOutputStream();
        try (var output = new MemoryCacheImageOutputStream(bytes)) {
            ImageIO.write(image, "png", output);
        }
        if (bytes.size() > MAX_BYTES) throw invalidIcon();
        return bytes.toByteArray();
    }

    static String encode(byte[] bytes) {
        return bytes == null ? null : Base64.getEncoder().encodeToString(bytes);
    }

    private static ResponseStatusException invalidIcon() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a 64 by 64 PNG basket icon");
    }
}
