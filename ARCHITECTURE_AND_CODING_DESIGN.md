# Kanban design

`KanbanWorkspace` holds named boards and supplies each board with the sample workspace's member IDs and workload threshold. It lists boards in creation order. An archived board remains available for reads and rejects mutations through any previously obtained board reference.

`KanbanBoard` holds immutable task records and per-column limits in memory. Card creation, moves, and assignments perform validation and update state under the same board lock. Two calls cannot claim the same final slot or both pass the workload check against the same pre-assignment count.

Java 17 is the compilation target. Maven runs JUnit and Spring MVC tests. The Java board logic has no framework dependencies.

The board derives overdue status from the card's due date, current column, and a calendar date supplied by the caller. The single-task flag, board-wide filter, and summary share the same rule. For integration, the application should supply the date in the workspace's agreed time zone.

`progress(today)` returns an immutable summary. The board holds the same lock throughout the calculation so the column and overdue counts describe the same state. The summary derives its total and completion percentage from the column counts.

## Spring Boot demo

Spring MVC serves the board UI and its JSON API from a single application. A `WorkspaceDirectory` supplies a workspace ID, name, current user, role, and members. The default implementation provides sample data, and the demo captures one workspace at startup. The local app listens on the loopback interface.

`/api/boards` lists and creates boards. Task and limit requests under `/api/boards/{boardId}` target the selected board. The API checks archive status under a database row lock before applying card or limit updates. The UI keeps archived boards selectable and refreshes after an archive conflict. The existing `/api/board` routes address the initial sample board.

`theme.css` defines shared tokens, responsive workspace layout, and component styles under `.workspace-theme`. The standalone `theme-preview.html` demonstrates them with native HTML and no board dependencies. Modules load the theme before their own stylesheet and keep module layout rules in that stylesheet. `board.css` owns the lane layout, capacity strip, board controls, and task cards. Cards show the title, assignee, and due date. A keyboard-accessible disclosure contains the move, assignment, edit, and delete controls.

The browser combines title, assignee, and overdue filters before displaying cards. The server snapshot still supplies the full-board progress and capacity. Dragging and choosing a destination both send the same move request and render the server result.

The layout takes cues from compact status-grouped cards, task filtering, and visible capacity. [Linear board layout](https://linear.app/docs/board-layout), [Trello board filters](https://support.atlassian.com/trello/docs/filtering-for-cards-on-a-board/), [Jira column configuration](https://support.atlassian.com/jira-software-cloud/docs/configure-columns/)

The browser sends the displayed assignee and saved card revision with an assignment. A workload warning leaves both values unchanged. Confirming the warning resends those values, and a revision mismatch triggers a board refresh. Older API callers that omit the revision still use the assignee comparison.

## Database persistence

`JdbcKanbanStore` stores board metadata, cards, and column limits in separate tables keyed by workspace and board. Flyway applies migrations from `db/kanban` and records them in `kanban_schema_history`. The Spring Boot demo defaults to a local H2 file configured to flush writes immediately. PostgreSQL uses the same migration.

For each board operation, the store locks the board row with `SELECT FOR UPDATE` under read committed isolation. It loads the saved cards and limits, restores the shared rules in `KanbanBoard`, applies the operation, and writes the changed rows. A new card starts at revision zero, and changes increment its revision. The transaction covers the rule check, row updates, and resulting snapshot. The board's initial seed uses the workspace and board key to handle concurrent starts.

## OSGi demo

The `osgi` Maven build creates a service provider bundle and a demo consumer bundle. The provider compiles the same `KanbanBoard` and `KanbanWorkspace` sources used by Spring Boot. Its manifest exports those types and the `KanbanService` interface. The provider activator registers a workspace factory in the OSGi service registry.

Apache Felix resolves the consumer's imports against the provider's exports. The consumer obtains and releases the service each time the scenario runs, so it can show service loss and recovery without restarting the consumer. Felix framework properties `kanban.demo.wip` and `kanban.demo.workload` configure the scenario. Both default to two. Each run creates a fresh sample workspace.

The demo JAR also has a standalone Java entry point that starts Felix and installs the two bundles. The launcher finds the provider JAR under `bundles` and Felix under `lib`, relative to the demo JAR.

## Group integration

For the group app, replace the sample directory with a request-scoped lookup, select the board using the authenticated workspace ID, and check permissions and current membership at the application boundary. Keep writes behind the store so capacity, workload, and archive checks share its transaction. Agree with the group on the location and ownership of the Kanban migrations.
