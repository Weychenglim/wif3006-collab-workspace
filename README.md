# WIF3006 Collaboration Workspace

This branch contains Module 3, the Kanban Task Board. The Spring Boot web demo and the Apache Felix OSGi console demo use the same board rules and sample workspace members.

## Run the demos

Use Java 17 or newer and Maven.

```powershell
mvn spring-boot:run
```

Open [the Kanban board](http://127.0.0.1:8080). Use the board selector to create, switch, rename, and archive boards. The first board has sample cards for demonstrating limits, workload warnings, and overdue tasks. Restarting reloads the sample data.

```powershell
mvn -f osgi/pom.xml clean verify
java -jar osgi/demo/target/kanban-osgi-demo.jar
```

The OSGi demo exercises the board rules and shows service discovery, loss, and recovery. Run `mvn clean test` for the Java and Spring tests.

## Reuse the theme

Load [theme.css](src/main/resources/static/theme.css) before module-specific styles and apply `workspace-theme` to the page body or module container. Use the `--ui-*` properties for fonts, surfaces, colors, spacing, and borders. The shared styles include forms, buttons, dialogs, and keyboard focus. Use `class="primary"` for a primary action or `class="notice"` for status information. Kanban layout rules live in [board.css](src/main/resources/static/board.css).
