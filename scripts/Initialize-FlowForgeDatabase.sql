-- Run in SSMS with an administrator connection. Create the two server logins
-- in SSMS before running this script. Keep their passwords outside this file.
USE master;
GO
IF SUSER_ID(N'flowforge_app') IS NULL OR SUSER_ID(N'flowforge_migration') IS NULL
    THROW 50000, 'Create flowforge_app and flowforge_migration server logins first.', 1;
IF DB_ID(N'FlowForge') IS NULL EXEC(N'CREATE DATABASE [FlowForge]');
GO

USE FlowForge;
GO
IF SUSER_ID(N'flowforge_app') IS NULL OR SUSER_ID(N'flowforge_migration') IS NULL
    THROW 50000, 'Create the two dedicated server logins first.', 1;
IF USER_ID(N'flowforge_app') IS NULL CREATE USER flowforge_app FOR LOGIN flowforge_app;
IF USER_ID(N'flowforge_migration') IS NULL CREATE USER flowforge_migration FOR LOGIN flowforge_migration;
IF DATABASE_PRINCIPAL_ID(N'flowforge_runtime') IS NULL CREATE ROLE flowforge_runtime;
IF IS_ROLEMEMBER(N'flowforge_runtime', N'flowforge_app') = 0
    ALTER ROLE flowforge_runtime ADD MEMBER flowforge_app;
IF IS_ROLEMEMBER(N'db_ddladmin', N'flowforge_migration') = 0
    ALTER ROLE db_ddladmin ADD MEMBER flowforge_migration;
GRANT SELECT, INSERT, UPDATE, DELETE ON SCHEMA::dbo TO flowforge_migration;
GRANT SELECT, INSERT, UPDATE, DELETE ON SCHEMA::dbo TO flowforge_runtime;
GO

-- Run this batch again after the initial Flyway migration to remove runtime access to its ledger.
IF OBJECT_ID(N'dbo.flyway_schema_history', N'U') IS NOT NULL
    DENY SELECT, INSERT, UPDATE, DELETE ON OBJECT::dbo.flyway_schema_history TO flowforge_runtime;
GO
