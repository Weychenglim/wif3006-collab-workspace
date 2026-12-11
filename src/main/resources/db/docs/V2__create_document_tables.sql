CREATE TABLE doc_document (
    workspace_id VARCHAR(128) NOT NULL,
    id VARCHAR(128) NOT NULL,
    owner_id VARCHAR(128) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('DRAFT', 'IN_REVIEW', 'APPROVED')),
    submitted_by VARCHAR(128),
    approved_by VARCHAR(128),
    approved_at TIMESTAMP WITH TIME ZONE,
    next_comment_id INTEGER NOT NULL CHECK (next_comment_id > 0),
    revision INTEGER NOT NULL CHECK (revision > 0),
    sort_order BIGINT GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (workspace_id, id)
);

CREATE TABLE doc_version (
    workspace_id VARCHAR(128) NOT NULL,
    document_id VARCHAR(128) NOT NULL,
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    author_id VARCHAR(128) NOT NULL,
    saved_at TIMESTAMP WITH TIME ZONE NOT NULL,
    title VARCHAR(120) NOT NULL,
    content TEXT NOT NULL,
    PRIMARY KEY (workspace_id, document_id, version_no),
    FOREIGN KEY (workspace_id, document_id) REFERENCES doc_document (workspace_id, id) ON DELETE CASCADE
);

CREATE TABLE doc_permission (
    workspace_id VARCHAR(128) NOT NULL,
    document_id VARCHAR(128) NOT NULL,
    member_id VARCHAR(128) NOT NULL,
    access_level VARCHAR(10) NOT NULL CHECK (access_level IN ('VIEW', 'EDIT')),
    PRIMARY KEY (workspace_id, document_id, member_id),
    FOREIGN KEY (workspace_id, document_id) REFERENCES doc_document (workspace_id, id) ON DELETE CASCADE
);

CREATE TABLE doc_comment (
    workspace_id VARCHAR(128) NOT NULL,
    document_id VARCHAR(128) NOT NULL,
    id INTEGER NOT NULL,
    author_id VARCHAR(128) NOT NULL,
    body VARCHAR(1000) NOT NULL,
    version_number INTEGER NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    resolved BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (workspace_id, document_id, id),
    FOREIGN KEY (workspace_id, document_id) REFERENCES doc_document (workspace_id, id) ON DELETE CASCADE
);

CREATE TABLE doc_workflow_event (
    workspace_id VARCHAR(128) NOT NULL,
    document_id VARCHAR(128) NOT NULL,
    seq INTEGER NOT NULL,
    from_status VARCHAR(20) NOT NULL,
    to_status VARCHAR(20) NOT NULL,
    by_id VARCHAR(128) NOT NULL,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    reason TEXT,
    PRIMARY KEY (workspace_id, document_id, seq),
    FOREIGN KEY (workspace_id, document_id) REFERENCES doc_document (workspace_id, id) ON DELETE CASCADE
);
