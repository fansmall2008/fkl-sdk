package com.fkl.sdk.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileTokenStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void savesLoadsOverwritesAndClears() {
        FileTokenStore store = new FileTokenStore(tempDir.resolve("conf/token.txt"));

        assertTrue(store.load().isEmpty());

        store.save("fka_aaa");
        assertEquals(Optional.of("fka_aaa"), store.load());

        store.save("fka_bbb");
        assertEquals(Optional.of("fka_bbb"), store.load());

        store.clear();
        assertTrue(store.load().isEmpty());
        assertFalse(store.file().toFile().exists());
    }

    @Test
    void rejectsBlankToken() {
        FileTokenStore store = new FileTokenStore(tempDir.resolve("token.txt"));
        assertThrows(IllegalArgumentException.class, () -> store.save("   "));
    }

    @Test
    void clearOnMissingFileIsNoop() {
        FileTokenStore store = new FileTokenStore(tempDir.resolve("missing/token.txt"));
        store.clear();
        assertTrue(store.load().isEmpty());
    }
}
