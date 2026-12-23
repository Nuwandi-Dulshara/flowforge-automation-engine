USE [master];
SET NOCOUNT ON;

IF DB_ID(N'FlowForge_Test') IS NULL
    THROW 51000, 'The dedicated FlowForge_Test database is required.', 1;

DECLARE @run nvarchar(32) = REPLACE(CONVERT(nvarchar(36), NEWID()), N'-', N'');
DECLARE @target sysname = N'FlowForge_Restore_' + @run;
IF DB_ID(@target) IS NOT NULL
    THROW 51001, 'The generated restore database already exists.', 1;

DECLARE @backupDirectory nvarchar(4000) = CONVERT(nvarchar(4000), SERVERPROPERTY('InstanceDefaultBackupPath'));
DECLARE @dataDirectory nvarchar(4000) = CONVERT(nvarchar(4000), SERVERPROPERTY('InstanceDefaultDataPath'));
IF @backupDirectory IS NULL OR @dataDirectory IS NULL
    THROW 51002, 'SQL Server default backup and data paths are required.', 1;

IF RIGHT(@backupDirectory, 1) NOT IN (N'\', N'/')
    SET @backupDirectory += CASE WHEN CHARINDEX(N'/', @backupDirectory) = 1 THEN N'/' ELSE N'\' END;
IF RIGHT(@dataDirectory, 1) NOT IN (N'\', N'/')
    SET @dataDirectory += CASE WHEN CHARINDEX(N'/', @dataDirectory) = 1 THEN N'/' ELSE N'\' END;

IF (SELECT COUNT(*) FROM sys.master_files WHERE database_id = DB_ID(N'FlowForge_Test')) <> 2
    THROW 51003, 'Expected one data file and one log file for the test database.', 1;

DECLARE @dataName sysname = (
    SELECT name FROM sys.master_files WHERE database_id = DB_ID(N'FlowForge_Test') AND type = 0
);
DECLARE @logName sysname = (
    SELECT name FROM sys.master_files WHERE database_id = DB_ID(N'FlowForge_Test') AND type = 1
);
IF @dataName IS NULL OR @logName IS NULL
    THROW 51004, 'The test database file metadata is incomplete.', 1;

DECLARE @backup nvarchar(4000) = @backupDirectory + @target + N'.bak';
DECLARE @dataPath nvarchar(4000) = @dataDirectory + @target + N'.mdf';
DECLARE @logPath nvarchar(4000) = @dataDirectory + @target + N'_log.ldf';
BACKUP DATABASE [FlowForge_Test] TO DISK = @backup WITH COPY_ONLY, CHECKSUM;
RESTORE VERIFYONLY FROM DISK = @backup WITH CHECKSUM;

DECLARE @restore nvarchar(max) = N'RESTORE DATABASE ' + QUOTENAME(@target)
    + N' FROM DISK = @file WITH CHECKSUM, RECOVERY, MOVE N'''
    + REPLACE(@dataName, N'''', N'''''') + N''' TO N'''
    + REPLACE(@dataPath, N'''', N'''''') + N''', MOVE N'''
    + REPLACE(@logName, N'''', N'''''') + N''' TO N'''
    + REPLACE(@logPath, N'''', N'''''') + N''';';
EXEC sys.sp_executesql @restore, N'@file nvarchar(4000)', @file = @backup;

DBCC CHECKDB (@target) WITH NO_INFOMSGS, ALL_ERRORMSGS;
DECLARE @verify nvarchar(max) = N'USE ' + QUOTENAME(@target) + N';
    IF NOT EXISTS (SELECT 1 FROM dbo.flyway_schema_history WHERE version = N''39'' AND success = 1)
        THROW 51005, ''The restored database is missing the expected migration.'', 1;
    SELECT DB_NAME() AS restored_database,
        (SELECT COUNT_BIG(*) FROM dbo.users) AS users,
        (SELECT COUNT_BIG(*) FROM dbo.workspaces) AS workspaces,
        (SELECT COUNT_BIG(*) FROM dbo.workflows) AS workflows,
        (SELECT COUNT_BIG(*) FROM dbo.workflow_versions) AS workflow_versions,
        (SELECT COUNT_BIG(*) FROM dbo.executions) AS executions,
        (SELECT COUNT_BIG(*) FROM dbo.platform_execution_settings) AS execution_settings;';
EXEC sys.sp_executesql @verify;
