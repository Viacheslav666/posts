package ru.posts.publisher.media;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import ru.posts.social.api.MediaAssetRef;

final class StoredMedia {
    private StoredMedia() {}

    static long maxBytes(MediaAssetRef asset) {
        long limit =
                switch (asset.kind()) {
                    case "image", "photo" -> 20L << 20;
                    case "video", "clip" -> 1024L << 20;
                    default -> 100L << 20;
                };
        // MediaAssetRef and adapters defensively copy the payload.
        return Math.min(limit, Runtime.getRuntime().maxMemory() / 4);
    }

    static MediaAssetRef validate(MediaAssetRef asset, byte[] bytes) {
        try {
            if (asset.sha256() != null
                    && !asset.sha256().isBlank()
                    && !HexFormat.of()
                            .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                            .equalsIgnoreCase(asset.sha256()))
                throw MediaPublishSupport.failure("media_integrity_failed");
            if ("image".equals(asset.kind()) || "photo".equals(asset.kind())) {
                checkJpeg(bytes);
            }
            return new MediaAssetRef(
                    asset.id(), asset.kind(), asset.mime(), bytes.length, asset.sha256(), asset.s3Key(), bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void checkJpeg(byte[] data) {
        int n = data.length;
        if (n <= 4 || data[0] != -1 || data[1] != (byte) 0xd8 || data[n - 2] != -1 || data[n - 1] != (byte) 0xd9)
            throw MediaPublishSupport.failure("media_integrity_failed");
        var reader = ImageIO.getImageReadersByFormatName("JPEG").next();
        try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(in, true, true);
            var param = reader.getDefaultReadParam();
            int step = Math.max(reader.getWidth(0), reader.getHeight(0)) / 512 + 1;
            param.setSourceSubsampling(step, step, 0, 0);
            reader.addIIOReadWarningListener((source, warning) -> {
                throw MediaPublishSupport.failure("media_integrity_failed");
            });
            reader.read(0, param);
        } catch (IOException | IllegalArgumentException e) {
            throw MediaPublishSupport.failure("media_integrity_failed");
        } finally {
            reader.dispose();
        }
    }
}
