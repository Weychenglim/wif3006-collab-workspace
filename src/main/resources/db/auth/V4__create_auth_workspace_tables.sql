CREATE TABLE auth_user (
    id VARCHAR(128) NOT NULL,
    username VARCHAR(64) NOT NULL,
    email VARCHAR(160) NOT NULL,
    display_name VARCHAR(120) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (id),
    UNIQUE (username),
    UNIQUE (email)
);

CREATE TABLE auth_workspace (
    id VARCHAR(128) NOT NULL,
    name VARCHAR(120) NOT NULL,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_by VARCHAR(128) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    sort_order BIGINT GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (id)
);

CREATE TABLE auth_membership (
    workspace_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER', 'GUEST')),
    joined_at TIMESTAMP WITH TIME ZONE NOT NULL,
    sort_order BIGINT GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (workspace_id, user_id),
    FOREIGN KEY (workspace_id) REFERENCES auth_workspace (id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES auth_user (id) ON DELETE CASCADE
);

CREATE TABLE auth_session (
    token VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    active_workspace_id VARCHAR(128),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (token),
    FOREIGN KEY (user_id) REFERENCES auth_user (id) ON DELETE CASCADE
);

CREATE TABLE auth_invite_code (
    code VARCHAR(64) NOT NULL,
    workspace_id VARCHAR(128) NOT NULL,
    target_role VARCHAR(20) NOT NULL CHECK (target_role IN ('MEMBER', 'GUEST')),
    created_by VARCHAR(128) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    max_uses INTEGER NOT NULL CHECK (max_uses > 0),
    used_count INTEGER NOT NULL DEFAULT 0 CHECK (used_count >= 0),
    revoked BOOLEAN NOT NULL DEFAULT FALSE,
    sort_order BIGINT GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (code),
    FOREIGN KEY (workspace_id) REFERENCES auth_workspace (id) ON DELETE CASCADE
);

CREATE TABLE auth_activity_log (
    seq BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id VARCHAR(128) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    action_type VARCHAR(64) NOT NULL,
    target_id VARCHAR(128),
    details VARCHAR(500),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    FOREIGN KEY (workspace_id) REFERENCES auth_workspace (id) ON DELETE CASCADE
);
