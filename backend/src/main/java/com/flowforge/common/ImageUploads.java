package com.flowforge.common;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Locale;
import javax.imageio.ImageIO;
import org.springframework.web.multipart.MultipartFile;

public final class ImageUploads {
    private ImageUploads() {}

    public static BufferedImage read(MultipartFile file, java.util.function.Supplier<ApiFailure> failure) {
        if (file.isEmpty() || file.getSize() > 2_097_152) throw failure.get();
        try (var input = file.getInputStream(); var imageInput = ImageIO.createImageInputStream(input)) {
            if (imageInput == null) throw failure.get();
            var readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) throw failure.get();
            var reader = readers.next();
            try {
                var format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("png") && !format.equals("jpeg")) throw failure.get();
                reader.setInput(imageInput, true, true);
                if (reader.getWidth(0) > 1024 || reader.getHeight(0) > 1024) throw failure.get();
                var source = reader.read(0);
                var sanitized = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
                var graphics = sanitized.createGraphics();
                try {
                    graphics.drawImage(source, 0, 0, null);
                } finally {
                    graphics.dispose();
                }
                return sanitized;
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException unreadable) {
            throw failure.get();
        }
    }

}
