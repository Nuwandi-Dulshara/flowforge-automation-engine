CREATE TABLE dbo.platform_metric_samples (
    sampled_at datetime2(0) NOT NULL PRIMARY KEY,
    heap_percent float NULL,
    process_cpu_percent float NULL,
    api_mean_ms float NULL,
    active_connections int NULL
);

CREATE TABLE dbo.platform_alert_rules (
    metric varchar(32) NOT NULL PRIMARY KEY,
    threshold float NOT NULL CHECK (threshold >= 0),
    cooldown_minutes int NOT NULL CHECK (cooldown_minutes BETWEEN 1 AND 1440),
    enabled bit NOT NULL,
    last_fired_at datetime2(0) NULL
);

INSERT INTO dbo.platform_alert_rules(metric,threshold,cooldown_minutes,enabled)
VALUES ('HEAP_PERCENT',90,30,0),('PROCESS_CPU_PERCENT',90,30,0),('API_MEAN_MS',1000,30,0),
       ('ACTIVE_CONNECTIONS',8,30,0);

CREATE TABLE dbo.platform_alert_events (
    id bigint IDENTITY PRIMARY KEY,
    metric varchar(32) NOT NULL REFERENCES dbo.platform_alert_rules(metric),
    observed float NOT NULL,
    threshold float NOT NULL,
    fired_at datetime2(0) NOT NULL,
    acknowledged_at datetime2(7) NULL,
    acknowledged_by uniqueidentifier NULL REFERENCES dbo.users(id)
);
CREATE INDEX ix_platform_alert_events_fired ON dbo.platform_alert_events(fired_at DESC,id DESC);
