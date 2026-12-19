CREATE TABLE users (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    email nvarchar(254) NOT NULL,
    normalized_email nvarchar(254) COLLATE Latin1_General_100_BIN2 NOT NULL UNIQUE,
    password_hash nvarchar(255) NOT NULL,
    display_name nvarchar(100) NOT NULL,
    avatar_key nvarchar(64) NULL,
    status nvarchar(20) NOT NULL CHECK (status IN ('PENDING', 'ACTIVE', 'DISABLED')),
    email_verified_at datetime2(7) NULL,
    failed_login_count int NOT NULL DEFAULT 0 CHECK (failed_login_count >= 0),
    locked_until datetime2(7) NULL,
    created_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME(),
    updated_at datetime2(7) NOT NULL DEFAULT SYSUTCDATETIME()
);

CREATE TABLE roles (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    code nvarchar(50) NOT NULL UNIQUE,
    name nvarchar(100) NOT NULL,
    scope nvarchar(20) NOT NULL CHECK (scope IN ('PLATFORM', 'WORKSPACE')),
    CONSTRAINT uq_roles_id_scope UNIQUE (id, scope)
);

CREATE TABLE permissions (
    id uniqueidentifier NOT NULL PRIMARY KEY,
    code nvarchar(80) NOT NULL UNIQUE,
    description nvarchar(200) NOT NULL
);

CREATE TABLE user_roles (
    user_id uniqueidentifier NOT NULL REFERENCES users(id),
    role_id uniqueidentifier NOT NULL,
    role_scope nvarchar(20) NOT NULL DEFAULT 'PLATFORM' CHECK (role_scope = 'PLATFORM'),
    PRIMARY KEY (user_id, role_id),
    FOREIGN KEY (role_id, role_scope) REFERENCES roles(id, scope)
);
CREATE INDEX ix_user_roles_role ON user_roles(role_id, role_scope);

CREATE TABLE role_permissions (
    role_id uniqueidentifier NOT NULL REFERENCES roles(id),
    permission_id uniqueidentifier NOT NULL REFERENCES permissions(id),
    PRIMARY KEY (role_id, permission_id)
);
CREATE INDEX ix_role_permissions_permission ON role_permissions(permission_id);
