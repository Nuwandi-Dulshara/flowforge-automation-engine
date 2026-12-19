CREATE TABLE folders (
    id uniqueidentifier PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES workspaces(id),
    parent_id uniqueidentifier NULL,
    name nvarchar(120) NOT NULL,
    normalized_name nvarchar(120) COLLATE Latin1_General_100_BIN2 NOT NULL,
    created_by uniqueidentifier NOT NULL REFERENCES users(id),
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    version bigint NOT NULL DEFAULT 0,
    UNIQUE (workspace_id, id),
    FOREIGN KEY (workspace_id, parent_id) REFERENCES folders(workspace_id, id),
    CHECK (parent_id IS NULL OR parent_id <> id)
);
CREATE UNIQUE INDEX ux_folders_root ON folders(workspace_id, normalized_name) WHERE parent_id IS NULL;
CREATE UNIQUE INDEX ux_folders_sibling ON folders(workspace_id, parent_id, normalized_name) WHERE parent_id IS NOT NULL;

CREATE TABLE workflows (
    id uniqueidentifier PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES workspaces(id),
    folder_id uniqueidentifier NULL,
    owner_user_id uniqueidentifier NOT NULL REFERENCES users(id),
    name nvarchar(120) NOT NULL,
    description nvarchar(2000) NOT NULL,
    category nvarchar(80) NOT NULL,
    visibility varchar(10) NOT NULL CHECK (visibility IN ('PRIVATE','SHARED')),
    lifecycle_status varchar(10) NOT NULL DEFAULT 'DRAFT' CHECK (lifecycle_status IN ('DRAFT','PUBLISHED')),
    active bit NOT NULL DEFAULT 0,
    definition_json nvarchar(max) NOT NULL DEFAULT N'{"schemaVersion":1,"nodes":[],"edges":[]}'
        CHECK (ISJSON(definition_json) = 1 AND DATALENGTH(definition_json) <= 524288),
    deleted_at datetime2(7) NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    version bigint NOT NULL DEFAULT 0,
    UNIQUE (workspace_id, id),
    FOREIGN KEY (workspace_id, folder_id) REFERENCES folders(workspace_id, id),
    FOREIGN KEY (owner_user_id) REFERENCES users(id),
    CHECK (active = 0 OR (lifecycle_status = 'PUBLISHED' AND deleted_at IS NULL))
);
CREATE INDEX ix_workflows_inventory ON workflows(workspace_id, deleted_at, lifecycle_status, updated_at DESC, id);
CREATE INDEX ix_workflows_folder ON workflows(workspace_id, folder_id);
CREATE TABLE tags (
    id uniqueidentifier PRIMARY KEY,
    workspace_id uniqueidentifier NOT NULL REFERENCES workspaces(id),
    name nvarchar(80) NOT NULL,
    normalized_name nvarchar(80) COLLATE Latin1_General_100_BIN2 NOT NULL,
    colour varchar(7) NOT NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    UNIQUE(workspace_id, id),
    UNIQUE(workspace_id, normalized_name)
);
CREATE TABLE workflow_tags (
    workspace_id uniqueidentifier NOT NULL,
    workflow_id uniqueidentifier NOT NULL,
    tag_id uniqueidentifier NOT NULL,
    PRIMARY KEY (workspace_id, workflow_id, tag_id),
    FOREIGN KEY (workspace_id, workflow_id) REFERENCES workflows(workspace_id, id),
    FOREIGN KEY (workspace_id, tag_id) REFERENCES tags(workspace_id, id)
);
CREATE INDEX ix_workflow_tags_tag ON workflow_tags(workspace_id, tag_id, workflow_id);
CREATE TABLE favourites (
    user_id uniqueidentifier NOT NULL REFERENCES users(id),
    workflow_id uniqueidentifier NOT NULL REFERENCES workflows(id),
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    PRIMARY KEY (user_id, workflow_id)
);
CREATE INDEX ix_favourites_workflow ON favourites(workflow_id);
