# Module 3 status

The standalone In Progress limit is implemented. The sample tasks are Write Report, Make Slides, and Record Demo. Tests cover a successful move, a rejected move with no state change, a successful retry, a duplicate move, and an unknown task.

The standalone overdue rule and filter are implemented. Tests use fixed dates and cover the due-date boundary, missing dates, finishing and reopening a task, changing or removing its date, filtering the board, and unknown tasks.

The standalone progress summary reports column counts, the overdue total, and the completion percentage. Tests cover an empty board, partial and complete boards, refreshed counts, and a move rejected by the WIP rule.

The standalone board and task workflows now include board creation, listing, renaming, and archiving, task creation, viewing, renaming, and deletion, configurable column limits, and workload warnings. Integration tests cover board isolation, archived boards, assignment confirmation, concurrent moves and assignments, and a complete project workflow.

From this folder, run `mvn clean test`. To run the integrated project scenario, use `mvn "-Dtest=KanbanWorkflowTest#completesAProjectAndKeepsItsSummaryAfterArchiving" test`.

The Spring Boot demo is runnable from this folder with `mvn spring-boot:run`. Open [the local board](http://127.0.0.1:8080). When the database is first created, the sample has In Progress full and Amy assigned to three unfinished cards. Changes persist on subsequent restarts. The demo uses calendar dates in Asia/Kuala_Lumpur.

The demo includes card management, column limits, workload confirmation, overdue filtering, and progress. The clean package build passed 30 tests. A Chromium smoke test of the packaged app covered card creation, edits and deletion, limit changes, blocked moves and retries, overdue filtering, progress, workload cancellation and confirmation, a competing assignment, and mobile layout.

## OSGi demo

From this folder, build and run the console demo:

```powershell
mvn -f osgi/pom.xml clean verify
java -jar osgi/demo/target/kanban-osgi-demo.jar
```

The launcher starts with the consumer waiting for the service, starts the provider, runs the board workflow, then stops and restarts the provider. It uses sample members and creates fresh, in-memory data each time the workflow runs. To change the sample limits, pass Java properties before `-jar`, for example `java "-Dkanban.demo.wip=3" "-Dkanban.demo.workload=1" -jar osgi/demo/target/kanban-osgi-demo.jar`.

The clean OSGi build passed five Felix integration tests. They cover package wiring, service discovery and restart, the Kanban workflow, configuration, and a separate JVM running the packaged application. The 30 Java and Spring tests also passed.

The browser demo supports creating, switching, renaming, and archiving boards and uses shared theme styles. HTTP tests cover board isolation, invalid input, and every write route on an archived board. Live access control and membership are pending.

The multi-board update passed 33 Java and Spring tests and five OSGi integration tests. Chromium checks covered keyboard focus, board switching, archive cancellation and confirmation, a stale edit from another tab, card isolation, column limits, workload confirmation, progress, and a 320-pixel layout.

The redesigned board shows assignees and due dates on compact cards and moves secondary controls into task actions. Title search, assignee filters, and the overdue filter work together. Desktop drag and drop and the keyboard move control use the same capacity checks. The shared theme now includes status tones, avatars, and focus styles.

Spring Boot persistence stores boards, cards, limits, archive status, and card revisions. The build passed 39 Java and Spring tests. All six persistence tests also passed on PostgreSQL 16.13. They cover restart, rollback, workspace isolation, concurrent seeding, concurrent moves and assignments, and stale confirmations. A Chromium test of the packaged app verified saved data after a forced process stop and restart. All five OSGi tests passed, and its console demo uses a fresh sample workspace for each scenario.

## UI review and theme handoff

The latest review aligned lane headers and filter controls, adjusted the narrow layout and touch targets, and restored keyboard focus after card updates and a stale archive edit. The shared stylesheet provides the workspace shell, controls, forms, content surfaces, and feedback. [Theme preview](http://127.0.0.1:8080/theme-preview.html) shows examples. The README has class names and integration instructions.

The packaged Spring Boot app passed 39 Java and Spring tests and the OSGi build passed five integration tests. Chromium checks covered 13 viewport widths from 320 to 1440 CSS pixels, touch controls, long text, board and task actions, filter results, loading failures, archived boards, and keyboard focus. Axe reported zero WCAG A/AA violations in the 11 board and preview states scanned. The other group modules can use the shared theme when their screens are integrated.
