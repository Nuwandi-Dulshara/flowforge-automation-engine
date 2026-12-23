package com.flowforge.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class DatabaseBackupsTest {
    @TempDir Path directory;

    @Test
    void skipsSchedulingAndExpiryWhenBackupsAreDisabled() {
        var db = mock(JdbcTemplate.class);
        var backups = new DatabaseBackups(db, false, "", true, 14);
        backups.enqueueDaily();
        backups.poll();
        backups.expireLocalFiles();
        verifyNoInteractions(db);
        backups.stop();
    }

    @Test
    void expiresOnlySelectedBackupFilesAndKeepsHistory() throws Exception {
        var db = mock(JdbcTemplate.class);
        var local = directory.toRealPath();
        var expired = UUID.randomUUID();
        var eligible = Files.createFile(local.resolve("flowforge-" + expired + ".bak"));
        var other = Files.createFile(local.resolve("another-backup.bak"));
        when(db.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<UUID>>any(), eq(-14)))
                .thenReturn(List.of(expired));

        var backups = new DatabaseBackups(db, true, local.toString(), false, 14);
        backups.expireLocalFiles();
        assertFalse(Files.exists(eligible));
        assertTrue(Files.exists(other));
        verify(db).update(startsWith("UPDATE platform_backups SET file_expired_at"), eq(expired.toString()));
        backups.stop();
    }
}
