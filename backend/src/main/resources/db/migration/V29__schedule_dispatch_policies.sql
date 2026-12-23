ALTER TABLE dbo.integration_schedules ADD
    misfire_policy varchar(10) NOT NULL CONSTRAINT df_integration_schedules_misfire DEFAULT 'SKIP'
        CHECK (misfire_policy IN ('SKIP','FIRE_ONCE','CATCH_UP')),
    overlap_policy varchar(5) NOT NULL CONSTRAINT df_integration_schedules_overlap DEFAULT 'SKIP'
        CHECK (overlap_policy IN ('SKIP','ALLOW','QUEUE')),
    recovery_count int NOT NULL CONSTRAINT df_integration_schedules_recovery DEFAULT 0 CHECK (recovery_count BETWEEN 0 AND 5),
    dispatch_after datetime2(7) NULL;
