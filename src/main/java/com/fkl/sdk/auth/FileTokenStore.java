package com.fkl.sdk.auth;

import com.fkl.sdk.exception.FkSdkException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Objects;
import java.util.Optional;

/**
 * Plain-file {@link TokenStore}: stores the token as a single line of UTF-8 text.
 * <p>
 * The file is written through a temp file + move, and on POSIX file systems its permissions are
 * restricted to the owner ({@code rw-------}). On Windows, place the file inside the user profile
 * directory and consider an ACL-restricted location.
 */
public final class FileTokenStore implements TokenStore {

    private final Path file;

    public FileTokenStore(Path file) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath();
    }

    public Path file() {
        return file;
    }

    @Override
    public Optional<String> load() {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            String token = Files.readString(file, StandardCharsets.UTF_8).trim();
            return token.isEmpty() ? Optional.empty() : Optional.of(token);
        } catch (IOException e) {
            throw new FkSdkException("Failed to read token store: " + file, e);
        }
    }

    @Override
    public void save(String token) {
        Objects.requireNonNull(token, "token");
        String value = token.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("token must not be blank");
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, value + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            restrictToOwner(tmp);
            try {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            throw new FkSdkException("Failed to write token store: " + file, e);
        }
    }

    @Override
    public void clear() {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new FkSdkException("Failed to clear token store: " + file, e);
        }
    }

    private static void restrictToOwner(Path path) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX file system (e.g. Windows): permissions are managed by the OS / user profile.
        }
    }
}
