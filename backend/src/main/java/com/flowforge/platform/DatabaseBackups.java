package com.flowforge.platform;

import com.flowforge.workspace.Workspaces;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap-admin")
public class DatabaseBackups {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DatabaseBackups.class);
    private final JdbcTemplate db;
    private final Path directory;
    private final boolean scheduled;
    private final int retentionDays;
    private final java.util.concurrent.atomic.AtomicBoolean processing = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.ExecutorService worker =
            java.util.concurrent.Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("flowforge-backup").factory());

    public DatabaseBackups(JdbcTemplate db, @Value("${FLOWFORGE_BACKUP_ENABLED:false}") boolean enabled,
            @Value("${FLOWFORGE_BACKUP_DIRECTORY:}") String directory,
            @Value("${FLOWFORGE_BACKUP_DAILY_ENABLED:false}") boolean scheduled,
            @Value("${FLOWFORGE_BACKUP_LOCAL_RETENTION_DAYS:0}") int retentionDays) {
        this.db = db;
        this.scheduled = scheduled;
        if (retentionDays < 0 || retentionDays > 3650) {
            throw new IllegalArgumentException("Backup retention must be between 0 and 3650 days.");
        }
        this.retentionDays = retentionDays;
        if (!enabled) {
            this.directory = null;
        } else {
            if (directory.isBlank()) throw new IllegalArgumentException("Set an absolute SQL Server backup directory.");
            var configured = Path.of(directory);
            if (!configured.isAbsolute() || !configured.equals(configured.normalize()) || configured.getParent()==null) {
                throw new IllegalArgumentException("Set an absolute SQL Server backup directory.");
            }
            this.directory = configured;
        }
    }

    public Map<String,Object> history() {
        return Map.of("enabled", directory!=null, "scheduled", directory!=null && scheduled,
                "retentionDays", retentionDays, "items", db.queryForList("""
                SELECT TOP (50) id,status,CONVERT(varchar(33),requested_at,126)+'Z' AS requestedAt,
                    CONVERT(varchar(33),finished_at,126)+'Z' AS finishedAt,
                    CASE WHEN scheduled_date IS NULL THEN 'MANUAL' ELSE 'SCHEDULED' END AS source,
                    CONVERT(varchar(33),file_expired_at,126)+'Z' AS expiredAt
                FROM platform_backups ORDER BY requested_at DESC,id
                """));
    }

    public UUID request(UUID actor) {
        if (directory==null) throw Workspaces.conflict("Database backups are disabled.");
        var id = UUID.randomUUID();
        var inserted = enqueue(id, actor);
        if (inserted==0) throw Workspaces.conflict("A database backup is already pending.");
        return id;
    }

    private int enqueue(UUID id, UUID actor) {
        return db.update("""
                DECLARE @day date=CASE WHEN ?=1 THEN CONVERT(date,SYSUTCDATETIME()) END;
                INSERT INTO platform_backups(id,requested_by,status,scheduled_date)
                SELECT ?,?,'QUEUED',@day WHERE NOT EXISTS (
                    SELECT 1 FROM platform_backups WITH (UPDLOCK,HOLDLOCK)
                    WHERE status IN ('QUEUED','RUNNING') OR scheduled_date=@day
                )
                """, actor == null, id.toString(), actor == null ? null : actor.toString());
    }

    @Scheduled(cron = "${FLOWFORGE_BACKUP_DAILY_CRON:0 0 2 * * *}", zone = "UTC")
    public void enqueueDaily() {
        if (directory != null && scheduled) enqueue(UUID.randomUUID(), null);
    }

    @Scheduled(cron = "${flowforge.backup.retention-cron:0 0 4 * * *}", zone = "UTC")
    public void expireLocalFiles() {
        if (directory == null || retentionDays == 0) return;
        var expired = db.query("""
                SELECT TOP (100) CONVERT(varchar(36),id)
                FROM platform_backups
                WHERE status='VERIFIED' AND file_expired_at IS NULL
                    AND finished_at<DATEADD(day,?,SYSUTCDATETIME())
                    AND id<>(SELECT TOP (1) id FROM platform_backups
                            WHERE status='VERIFIED' AND file_expired_at IS NULL ORDER BY finished_at DESC,id DESC)
                ORDER BY finished_at,id
                """, (row, index) -> UUID.fromString(row.getString(1)), -retentionDays);
        for (var id : expired) {
            try {
                if (!directory.toRealPath().equals(directory)) {
                    log.warn("Backup retention requires a canonical local backup directory");
                    return;
                }
                var file = directory.resolve(backupFilename(id));
                if (Files.isSymbolicLink(file)) {
                    log.warn("Skipping retention for backup {} because its file is a symbolic link", id);
                    continue;
                }
                Files.deleteIfExists(file);
                db.update("UPDATE platform_backups SET file_expired_at=SYSUTCDATETIME() WHERE id=? AND file_expired_at IS NULL",
                        id.toString());
            } catch (IOException failure) {
                log.warn("Could not expire backup {}", id);
            }
        }
    }

    private static String backupFilename(UUID id) {
        return "flowforge-" + id + ".bak";
    }

    @Scheduled(fixedDelayString="${flowforge.backup.poll-ms:30000}")
    public void poll() {
        if (directory==null || !processing.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try {
                process();
            } finally {
                processing.set(false);
            }
        });
    }

    @jakarta.annotation.PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    private void process() {
        List<String> claimed;
        try {
            claimed = db.query("""
                    WITH next_backup AS (
                        SELECT TOP (1) id,status,started_at FROM platform_backups WITH (UPDLOCK,READPAST,READCOMMITTEDLOCK)
                        WHERE status='QUEUED' ORDER BY requested_at,id
                    )
                    UPDATE next_backup SET status='RUNNING',started_at=SYSUTCDATETIME()
                    OUTPUT CONVERT(varchar(36),inserted.id)
                    """, (row,index) -> row.getString(1));
        } catch (org.springframework.dao.DuplicateKeyException running) {
            return;
        }
        if (claimed.isEmpty()) return;
        var id = UUID.fromString(claimed.getFirst());
        var file = directory.resolve(backupFilename(id)).toString();
        String status;
        try {
            db.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
                try (var statement = connection.prepareStatement("""
                        DECLARE @database sysname=DB_NAME(), @destination nvarchar(4000)=?;
                        BACKUP DATABASE @database TO DISK=@destination WITH COPY_ONLY,CHECKSUM;
                        RESTORE VERIFYONLY FROM DISK=@destination WITH CHECKSUM;
                        """)) {
                    statement.setString(1,file);
                    statement.setQueryTimeout(1800);
                    statement.execute();
                    while (statement.getMoreResults() || statement.getUpdateCount()!=-1) {
                        // Consume the complete batch so verification failures reach the caller.
                    }
                }
                return null;
            });
            status = "VERIFIED";
        } catch (DataAccessException failed) {
            status = "FAILED";
        }
        db.update("UPDATE platform_backups SET status=?,finished_at=SYSUTCDATETIME() WHERE id=?", status,id.toString());
    }
}
