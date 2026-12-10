# Module 3 Kanban Task Board

## Boards and tasks

- Create, list, rename, and archive boards. Archived boards remain readable and prevent edits.
- Create, view, rename, and delete cards. Cards start in To Do. Deleting a card also removes its contribution to workload and overdue counts.
- Use three columns: To Do, In Progress, and Done.
- Set or remove a positive limit for any column. The initial limit applies to In Progress.
- Return a column-full result and preserve the task's current column when the limit is reached.
- Apply capacity checks to new cards as well as moves. Lowering a limit preserves current cards and blocks new entries until the column has space.
- Treat a request to move a task to its current column as a no-op.

## Workload warnings

- Allow assignment and unassignment using workspace member IDs.
- When an assignment would exceed the configured number of unfinished cards per member on the same board, require confirmation. Leave the existing assignment intact until confirmation.
- Exclude Done cards and cards on other boards from the count. Assigning a Done card does not increase workload.

## Overdue tasks

- A task can have an optional calendar due date. The date can be changed or cleared.
- A task is overdue when its due date is before the board's current date and its current column is To Do or In Progress.
- Flag overdue tasks without changing their columns. Allow the board to show only overdue tasks.

## Board progress summary

- Count the tasks in To Do, In Progress, and Done. Their sum is the board total.
- Report overdue tasks separately. Each overdue task still belongs to its current column.
- Calculate completion as the percentage of tasks in Done, rounded down to a whole number. An empty board is 0% complete.

## Spring Boot demo

- Provide a local three-column demo with sample workspace members. Create, switch, rename, and archive boards. Keep archived boards visible with read-only card and progress information.
- Create, edit, delete, move, assign, and unassign cards. Move a card by dragging it to a column or choosing a destination from its actions.
- Search by task title and filter by assignee or overdue status. Keep the progress totals and column capacity based on the entire board.
- Confirm or cancel an assignment that exceeds the workload threshold. Reject a browser confirmation when the card revision has changed since the dialog opened.
- Provide a responsive shared theme with a workspace shell, navigation, page layouts, controls, forms, dialogs, feedback states, badges, avatars, progress, cards, lists, and tables. Include a standalone component preview with markup teammates can reuse.
- Keep column headers, cards, and filters aligned at desktop and tablet widths. Support stacked columns, touch controls, long names, and keyboard interaction on narrow screens.

## Spring Boot persistence

- Preserve boards, archived state, cards, due dates, assignees, and per-column limits across restarts.
- Seed the sample board once per workspace. Preserve edits and deletions on subsequent starts.
- Keep capacity and workload checks in the same database transaction as the corresponding update. Roll back the operation if any database write fails.
- Support a local H2 file for independent use and PostgreSQL through JDBC configuration.

## OSGi demo

- Run the shared Kanban rules in an Apache Felix framework using sample members.
- Register the workspace factory as an OSGi service and discover it from a separate demo bundle.
- Demonstrate boards and cards, column limits, workload warnings, overdue flags, and progress in the console.
- Handle a missing provider gracefully and resume the demo when the service returns.

## Remaining module scope

- Connect to the team's workspace and member data for access and assignment.
- Verify the module in the shared app with live workspace membership, real authorization, and the group's database configuration.
