CREATE TABLE kanban_board (
    workspace_id VARCHAR(128) NOT NULL,
    id VARCHAR(128) NOT NULL,
    name VARCHAR(80) NOT NULL,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    sort_order BIGINT GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (workspace_id, id)
);

CREATE TABLE kanban_task (
    workspace_id VARCHAR(128) NOT NULL,
    board_id VARCHAR(128) NOT NULL,
    id VARCHAR(128) NOT NULL,
    title TEXT NOT NULL,
    column_name VARCHAR(20) NOT NULL CHECK (column_name IN ('TODO', 'IN_PROGRESS', 'DONE')),
    due_date DATE,
    assignee_id VARCHAR(128),
    revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
    sort_order BIGINT GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (workspace_id, board_id, id),
    FOREIGN KEY (workspace_id, board_id) REFERENCES kanban_board (workspace_id, id)
);

CREATE TABLE kanban_column_limit (
    workspace_id VARCHAR(128) NOT NULL,
    board_id VARCHAR(128) NOT NULL,
    column_name VARCHAR(20) NOT NULL CHECK (column_name IN ('TODO', 'IN_PROGRESS', 'DONE')),
    max_tasks INTEGER NOT NULL CHECK (max_tasks > 0),
    PRIMARY KEY (workspace_id, board_id, column_name),
    FOREIGN KEY (workspace_id, board_id) REFERENCES kanban_board (workspace_id, id)
);
