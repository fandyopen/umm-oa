package com.seal.oa.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Persists a global JWT generation outside the business database so database restore cannot roll it back. */
@Service
public class AuthSessionEpoch {
    private final Path file;
    private volatile long current;

    public AuthSessionEpoch(@Value("${app.auth-session-epoch-file:./data/auth-session-epoch}") String file) {
        this.file = Path.of(file).toAbsolutePath().normalize();
        this.current = read();
    }

    public long current() {
        return current;
    }

    public synchronized long invalidateAll() {
        long next = current + 1;
        Path temporary = null;
        try {
            Files.createDirectories(file.getParent());
            temporary = Files.createTempFile(file.getParent(), ".auth-session-epoch-", ".tmp");
            Files.writeString(temporary, Long.toString(next), StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            current = next;
            return next;
        } catch (IOException exception) {
            if (temporary != null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
            throw new IllegalStateException("Unable to persist the global session epoch", exception);
        }
    }

    private long read() {
        try {
            if (!Files.isRegularFile(file)) return 0;
            return Math.max(0, Long.parseLong(Files.readString(file).trim()));
        } catch (Exception ignored) {
            return 0;
        }
    }
}
