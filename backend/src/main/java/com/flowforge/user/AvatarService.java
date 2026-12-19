package com.flowforge.user;

import com.flowforge.auth.AuthService;
import com.flowforge.common.ApiFailure;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

@Service
public class AvatarService {
    private final Path storage;
    private final AuthService accounts;

    public AvatarService(AuthService accounts, @Value("${AVATAR_DIRECTORY:../var/avatars}") String directory) {
        this.accounts = accounts;
        this.storage = Path.of(directory).toAbsolutePath().normalize();
    }

    @Transactional
    public void upload(UUID userId, MultipartFile upload) throws IOException {
        var image = readImage(upload);
        var user = accounts.requireUser(userId, true);
        Path existing = resolve(user.avatarKey());
        String key = UUID.randomUUID() + ".png";
        Files.createDirectories(storage);
        Path stored = resolve(key);
        try {
            if (!ImageIO.write(image, "PNG", stored.toFile())) throw new IOException("PNG encoder unavailable");
        } catch (IOException failure) {
            removeQuietly(stored);
            throw failure;
        }
        onCompletion(existing, stored);
        user.changeAvatar(key);
    }

    @Transactional
    public void remove(UUID userId) {
        var user = accounts.requireUser(userId, true);
        onCompletion(resolve(user.avatarKey()), null);
        user.changeAvatar(null);
    }

    public byte[] content(UUID userId) throws IOException {
        var path = resolve(accounts.requireUser(userId, false).avatarKey());
        if (path == null || !Files.isRegularFile(path)) {
            throw new ApiFailure(HttpStatus.NOT_FOUND, "AVATAR_MISSING", "An avatar has not been uploaded.");
        }
        return Files.readAllBytes(path);
    }

    private BufferedImage readImage(MultipartFile file) throws IOException {
        if (file.isEmpty() || file.getSize() > 2_097_152) throw invalid();
        try (var input = file.getInputStream(); var imageInput = ImageIO.createImageInputStream(input)) {
            if (imageInput == null) throw invalid();
            var readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) throw invalid();
            var reader = readers.next();
            try {
                var format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("png") && !format.equals("jpeg")) throw invalid();
                reader.setInput(imageInput, true, true);
                if (reader.getWidth(0) > 1024 || reader.getHeight(0) > 1024) throw invalid();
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
        } catch (IOException | IllegalArgumentException failure) {
            throw invalid();
        }
    }

    private void onCompletion(Path oldFile, Path newFile) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                removeQuietly(status == STATUS_COMMITTED ? oldFile : newFile);
            }
        });
    }

    private Path resolve(String key) {
        if (key == null) return null;
        if (!key.matches("[0-9a-f-]{36}\\.png")) throw new IllegalStateException("Invalid avatar identifier");
        return storage.resolve(key);
    }

    private void removeQuietly(Path path) {
        if (path == null) return;
        try {
            Files.deleteIfExists(path);
        } catch (IOException error) {
            LoggerFactory.getLogger(AvatarService.class).warn("Obsolete avatar could not be removed");
        }
    }

    private ApiFailure invalid() {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_AVATAR", "Select a PNG or JPEG image up to 2 MiB and 1024 × 1024 pixels.");
    }
}
