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

Run the Spring Boot demo and open [the theme preview](http://127.0.0.1:8080/theme-preview.html). Copy the markup from [the preview source](src/main/resources/static/theme-preview.html) for any module screen. Load [theme.css](src/main/resources/static/theme.css) before your module stylesheet and put `workspace-theme` on the page body or on a wrapper containing your screen and its dialogs.

```html
<link rel="stylesheet" href="/theme.css">
<body class="workspace-theme">
    <main class="ui-main ui-stack">
        <header class="ui-page-header">
            <h1 class="ui-page-title">Documents</h1>
            <button class="ui-button--primary" type="button">New document</button>
        </header>
        <p class="ui-empty">No documents yet.</p>
    </main>
</body>
```

| For | Use |
| --- | --- |
| Workspace layout | `ui-workspace`, `ui-rail`, `ui-rail-body`, `ui-brand`, `ui-account`, `ui-nav`, `ui-main`, `ui-page-header`, `ui-page-title`, `ui-skip-link` |
| Actions and filters | Native buttons, `ui-button--primary`, `ui-button--quiet`, `ui-button--danger`, `ui-button--destructive`, `ui-button--compact`, `ui-icon-button`, `ui-text-button`, `ui-toolbar`, `ui-search`, `ui-check` |
| Forms and dialogs | Native fields and `dialog`, `ui-field`, `ui-dialog__title`, `ui-dialog__actions`, `ui-help`, `ui-form-error` |
| Feedback and identity | `ui-notice`, `ui-status`, `ui-empty`, `ui-badge`, `ui-avatar`, `ui-progress` |
| Content surfaces | `ui-stack`, `ui-panel`, `ui-card`, `ui-list`, `ui-table-scroll`, `ui-table` |

Use `data-tone="success"`, `"warning"`, or `"danger"` for badges, notices, and status text. Give icon buttons accessible names, label every field, and use `role="status"` for updates or `role="alert"` for form errors. Call the native dialog's `showModal()` from your module and use the labeled title and action markup from the preview. Use `--ui-*` tokens for module-specific spacing, colors, and type. The styles work with plain HTML and have no JavaScript dependency.
