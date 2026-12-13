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

## Module 2: Channel Messaging & Moderation

Module 2 manages channels and messages with threaded replies, a pluggable keyword and profanity filter, pinned announcements and message search. The Spring Boot web demo and the Apache Felix OSGi console demo use the same messaging rules in `edu.wif3006.messaging`.

```powershell
mvn spring-boot:run
```

Open [channel messaging](http://127.0.0.1:8080/channels.html). Use **Acting as (demo)** to switch between Amy, Ben and Cam; the page sends the chosen member in the `X-Demo-User` header until Module 1 login replaces it. The sample channels are *#general* (owned by Amy, with a pinned announcement and a thread), *#random* (owned by Ben) and the private *#project-leads* (Amy and Ben only). The page refreshes the open channel every 5 seconds.

Filters are Spring beans that implement `MessageFilter`. Set `messaging.filters.profanity.enabled=false` in `application.properties` to remove the profanity filter, and list banned words or phrases in `messaging.filters.banned-keywords` (default `buy now,quiz answers`).

```powershell
mvn -f osgi/pom.xml clean verify
java -jar osgi/messaging-demo/target/messaging-osgi-demo.jar
```

The OSGi demo installs three bundles: the messaging service, the profanity filter and the demo consumer. It walks through all five use cases, stops the profanity filter bundle so a rude message gets through, starts it again so the message is blocked, then shows the messaging service lost when its bundle stops and found again when it restarts.

| Use case | Tests |
| --- | --- |
| UC-2.1 Manage channels and messages | `ChannelManagementTest` |
| UC-2.2 Threaded replies | `ThreadedReplyTest` |
| UC-2.3 Pluggable keyword and profanity filter | `MessageFilterTest` |
| UC-2.4 Pin announcements | `PinAnnouncementTest` |
| UC-2.5 Search messages by keyword | `MessageSearchTest` |
| REST API and page | `MessagingWebTest` |
| Database storage | `MessagingPersistenceTest` |
| OSGi bundles | `MessagingOsgiRuntimeIT` |

Run `mvn clean test` for the Java and Spring tests, and `mvn -f osgi/pom.xml clean verify` for the OSGi tests.

## Module 4: Shared Document Hub

Module 4 manages shared documents with version history and restore, share permissions, comments, and a draft to approved workflow. The Spring Boot web demo and the Apache Felix OSGi console demo use the same document rules in `edu.wif3006.docs`.

```powershell
mvn spring-boot:run
```

Open [the document hub](http://127.0.0.1:8080/docs.html). Use **Acting as (demo)** to switch between Amy, Ben and Cam; the page sends the chosen member in the `X-Demo-User` header until Module 1 login replaces it. The sample documents start in each status: *Project proposal* (draft), *Meeting notes week 10* (in review, waiting for Amy), *Coding guidelines* (approved) and *Report draft* (rejected once). Approvers are set with `docs.approvers` in `application.properties` (default `amy`). Approvers can view and comment on any document in review, but only edit documents shared with them.

```powershell
mvn -f osgi/pom.xml clean verify
java -jar osgi/docs-demo/target/docs-osgi-demo.jar
```

The OSGi demo walks through all five use cases, then shows the document hub service lost when its bundle stops and found again when it restarts. Add `-Ddocs.demo.approver=cam` before `-jar` to change the approver.

| Use case | Tests |
| --- | --- |
| UC-4.1 Manage shared documents | `DocumentManagementTest` |
| UC-4.2 Version history and restore | `VersionHistoryTest` |
| UC-4.3 Share permissions | `SharePermissionTest` |
| UC-4.4 Document comments | `DocumentCommentTest` |
| UC-4.5 Draft to approved workflow | `ApprovalWorkflowTest` |
| REST API and page | `DocumentWebTest` |
| Database storage | `DocumentPersistenceTest` |
| OSGi bundles | `DocsOsgiRuntimeIT` |

Run `mvn clean test` for the Java and Spring tests, and `mvn -f osgi/pom.xml clean verify` for the OSGi tests.

## Module 1: Workspace & User Management

Module 1 (`collab-auth`) manages user registration and login, workspaces and membership, role-based access control (`OWNER`, `ADMIN`, `MEMBER`, `GUEST`), invite code join workflows, and workspace activity logging. The Spring Boot web app and Apache Felix OSGi console demo share the pure-Java domain rules in `edu.wif3006.auth`.

```powershell
mvn spring-boot:run
```

Open [Workspace & User Management](http://127.0.0.1:8080/auth.html). Demo accounts (`amy` as `OWNER`, `ben` and `cam` as `MEMBER`, password `password123`) and sample invite code `JOIN-DEMO-2026` are seeded into the `student-demo` workspace on first run. Signed-in sessions resolve `WorkspaceDirectory` (for Kanban) and `ActingMember` (for Shared Document Hub), while keeping `X-Demo-User` fallback for unauthenticated demo requests.

To run the persistence suite on PostgreSQL, set `KANBAN_TEST_POSTGRES_URL` to a disposable PostgreSQL database along with `KANBAN_DB_USER` and `KANBAN_DB_PASSWORD`, then run `mvn "-Dtest=AuthPersistenceTest" test`.

```powershell
mvn -f osgi/pom.xml clean verify
java -jar osgi/auth-demo/target/auth-osgi-demo.jar
```

The OSGi demo runs all five use cases, then stops and restarts the auth service bundle to demonstrate service loss and recovery. Add `-Dauth.demo.inviteMaxUses=2` before `-jar` to test multi-use invites.

| Use case | Tests |
| --- | --- |
| UC-1.1 Register & log in | `AuthenticationTest` |
| UC-1.2 Manage workspaces & members | `WorkspaceManagementTest` |
| UC-1.3 Role-based access control | `RoleAccessControlTest` |
| UC-1.4 Invite code join workflow | `InviteCodeWorkflowTest` |
| UC-1.5 Workspace activity log | `ActivityLogTest` |
| REST API, DI integration & page | `AuthWebTest` |
| Database storage (H2 & PostgreSQL) | `AuthPersistenceTest` |
| OSGi bundles | `AuthOsgiRuntimeIT` |
