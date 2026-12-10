# WIF3006 Collaboration Workspace

This branch contains Module 3, the Kanban Task Board. The Spring Boot web demo and the Apache Felix OSGi console demo use the same board rules and sample workspace members.

## Run the demos

Use Java 17 or newer and Maven.

```powershell
mvn spring-boot:run
```

Open [the Kanban board](http://127.0.0.1:8080). Use the board selector to create, switch, rename, and archive boards. Search for a task or filter by assignee and overdue status. Drag a card to another column or open its actions to move it with the keyboard. The first board has sample cards for demonstrating limits, workload warnings, and overdue tasks. The local H2 database lives under `data/` and preserves changes across restarts.

```powershell
mvn -f osgi/pom.xml clean verify
java -jar osgi/demo/target/kanban-osgi-demo.jar
```

The OSGi demo exercises the board rules and shows service discovery, loss, and recovery. Run `mvn clean test` for the Java and Spring tests.

## PostgreSQL configuration

Set `KANBAN_DB_URL` to a PostgreSQL JDBC URL, and provide `KANBAN_DB_USER` and `KANBAN_DB_PASSWORD` through your environment. The application applies the Kanban migrations on startup. Choose a database or schema where the application can create and update its tables. The default Spring demo still uses sample members.

To run the persistence suite on PostgreSQL, set `KANBAN_TEST_POSTGRES_URL` to a disposable PostgreSQL database, set the same user and password variables, and run `mvn "-Dtest=KanbanPersistenceTest" test`. The tests create isolated schemas using the supplied account.

## Reuse the theme

Load the shared theme before module-specific styles and apply `workspace-theme` to the page body or module container. Use the `--ui-*` properties for fonts, surfaces, colors, spacing, and borders. The theme includes forms, buttons, dialogs, badges, avatars, notices, and keyboard focus. Use `primary` for primary actions and `ui-badge` with `data-tone="danger"`, `"warning"`, or `"success"` for status. [Shared theme](src/main/resources/static/theme.css) · [Kanban layout](src/main/resources/static/board.css)
