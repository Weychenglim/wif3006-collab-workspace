# Kanban design

`KanbanWorkspace` holds named boards and supplies each board with the sample workspace's member IDs and workload threshold. It lists boards in creation order. An archived board remains available for reads and rejects mutations through any previously obtained board reference.

`KanbanBoard` holds immutable task records and per-column limits in memory. Card creation, moves, and assignments perform validation and update state under the same board lock. Two calls cannot claim the same final slot or both pass the workload check against the same pre-assignment count.

Java 17 is the compilation target. Maven runs JUnit and Spring MVC tests. The Java board logic has no framework dependencies.

The board derives overdue status from the card's due date, current column, and a calendar date supplied by the caller. The single-task flag, board-wide filter, and summary share the same rule. For integration, the application should supply the date in the workspace's agreed time zone.

`progress(today)` returns an immutable summary. The board holds the same lock throughout the calculation so the column and overdue counts describe the same state. The summary derives its total and completion percentage from the column counts.

## Spring Boot demo

Spring MVC serves the board UI and its JSON API from a single application. A `WorkspaceDirectory` supplies a workspace ID, name, current user, role, and members. The default implementation provides sample data. The demo captures one workspace at startup and keeps all its boards in memory. The local app listens on the loopback interface.

`/api/boards` lists and creates boards. Task and limit requests under `/api/boards/{boardId}` target the selected board. The API checks archive status under the board lock before applying card or limit updates. The UI keeps archived boards selectable and refreshes after an archive conflict. The existing `/api/board` routes address the initial sample board.

`theme.css` defines shared tokens and base styles under `.workspace-theme`. `board.css` uses those tokens for the Kanban layout and column indicators. Cards show their title, assignee, and due date. A keyboard-accessible disclosure contains the move, assignment, edit, and delete controls.

The browser combines title, assignee, and overdue filters before displaying cards. The server snapshot still supplies the full-board progress and capacity. Dragging and choosing a destination both send the same move request and render the server result.

The layout takes cues from compact status-grouped cards, task filtering, and visible capacity. [Linear board layout](https://linear.app/docs/board-layout), [Trello board filters](https://support.atlassian.com/trello/docs/filtering-for-cards-on-a-board/), [Jira column configuration](https://support.atlassian.com/jira-software-cloud/docs/configure-columns/)

The API synchronizes the assignee comparison and the assignment on the board. The first request carries the assignee seen by the user. Confirming a warning sends that same value back. If someone else has changed the assignee, the browser receives a conflict and refreshes the board.

## OSGi demo

The `osgi` Maven build creates a service provider bundle and a demo consumer bundle. The provider compiles the same `KanbanBoard` and `KanbanWorkspace` sources used by Spring Boot. Its manifest exports those types and the `KanbanService` interface. The provider activator registers a workspace factory in the OSGi service registry.

Apache Felix resolves the consumer's imports against the provider's exports. The consumer obtains and releases the service each time the scenario runs, so it can show service loss and recovery without restarting the consumer. Felix framework properties `kanban.demo.wip` and `kanban.demo.workload` configure the scenario. Both default to two. Each run creates a fresh sample workspace.

The demo JAR also has a standalone Java entry point that starts Felix and installs the two bundles. The launcher finds the provider JAR under `bundles` and Felix under `lib`, relative to the demo JAR.

## Group integration

For the group app, replace the sample directory with a request-scoped lookup, select the board using the authenticated workspace ID, and check permissions and current membership at the application boundary. When boards are persisted, coordinate writes for the same board and make capacity and workload checks part of the corresponding transactions. A stored card version can identify intervening edits even if an assignment changes and then returns to its original value.
