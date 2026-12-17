CREATE TABLE msg_channel (
    workspace_id VARCHAR(128) NOT NULL,
    id VARCHAR(64) NOT NULL,
    name VARCHAR(40) NOT NULL,
    description VARCHAR(200) NOT NULL,
    private_channel BOOLEAN NOT NULL,
    owner_id VARCHAR(128) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    next_message_id BIGINT NOT NULL CHECK (next_message_id > 0),
    sort_order BIGINT GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (workspace_id, id)
);

CREATE TABLE msg_channel_member (
    workspace_id VARCHAR(128) NOT NULL,
    channel_id VARCHAR(64) NOT NULL,
    member_id VARCHAR(128) NOT NULL,
    PRIMARY KEY (workspace_id, channel_id, member_id),
    FOREIGN KEY (workspace_id, channel_id) REFERENCES msg_channel (workspace_id, id) ON DELETE CASCADE
);

CREATE TABLE msg_message (
    workspace_id VARCHAR(128) NOT NULL,
    channel_id VARCHAR(64) NOT NULL,
    id BIGINT NOT NULL,
    author_id VARCHAR(128) NOT NULL,
    body VARCHAR(2000) NOT NULL,
    parent_id BIGINT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    edited_at TIMESTAMP WITH TIME ZONE,
    pinned_by VARCHAR(128),
    pinned_at TIMESTAMP WITH TIME ZONE,
    PRIMARY KEY (workspace_id, channel_id, id),
    FOREIGN KEY (workspace_id, channel_id) REFERENCES msg_channel (workspace_id, id) ON DELETE CASCADE,
    FOREIGN KEY (workspace_id, channel_id, parent_id) REFERENCES msg_message (workspace_id, channel_id, id)
        ON DELETE CASCADE
);

CREATE INDEX msg_message_parent ON msg_message (workspace_id, channel_id, parent_id);
