CREATE TABLE dbo.lua_scripts (
    id uniqueidentifier PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES dbo.workspaces(id),
    name nvarchar(120) NOT NULL,
    description nvarchar(500) NOT NULL,
    version int NOT NULL CHECK (version > 0),
    created_by uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    deleted_at datetime2(7) NULL
);
CREATE UNIQUE INDEX ux_lua_scripts_name ON dbo.lua_scripts(workspace_id,name) WHERE deleted_at IS NULL;

CREATE TABLE dbo.lua_script_versions (
    script_id uniqueidentifier NOT NULL REFERENCES dbo.lua_scripts(id),
    version int NOT NULL CHECK (version > 0),
    encrypted_source varbinary(max) NOT NULL,
    created_by uniqueidentifier NOT NULL REFERENCES dbo.users(id),
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    PRIMARY KEY(script_id,version)
);
