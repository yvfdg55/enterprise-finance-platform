CREATE TABLE identity_users (
    id UUID PRIMARY KEY,
    status VARCHAR(24) NOT NULL CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED', 'DISABLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE identity_roles (
    id UUID PRIMARY KEY,
    code VARCHAR(64) NOT NULL UNIQUE
);

CREATE TABLE identity_permissions (
    id UUID PRIMARY KEY,
    code VARCHAR(96) NOT NULL UNIQUE
);

CREATE TABLE identity_user_roles (
    user_id UUID NOT NULL REFERENCES identity_users(id) ON DELETE CASCADE,
    role_id UUID NOT NULL REFERENCES identity_roles(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE identity_role_permissions (
    role_id UUID NOT NULL REFERENCES identity_roles(id) ON DELETE CASCADE,
    permission_id UUID NOT NULL REFERENCES identity_permissions(id) ON DELETE CASCADE,
    PRIMARY KEY (role_id, permission_id)
);

CREATE INDEX idx_identity_user_roles_role_id ON identity_user_roles(role_id);
CREATE INDEX idx_identity_role_permissions_permission_id ON identity_role_permissions(permission_id);
