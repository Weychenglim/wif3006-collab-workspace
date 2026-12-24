package team15.hub;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.function.Consumer;
import team15.hub.HubModels.State;

public final class JdbcHubStore {
    private record Revision(long version, State state) {}

    private final DataSource database;
    private final ObjectMapper json;

    public JdbcHubStore(DataSource database, ObjectMapper json) {
        this.database = database;
        this.json = json;
        try (Connection connection = database.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("""
                CREATE TABLE IF NOT EXISTS module5_workspace_hub (
                    workspace_id VARCHAR(64) PRIMARY KEY,
                    revision BIGINT NOT NULL,
                    document TEXT NOT NULL
                )
                """);
        } catch (SQLException error) {
            throw new IllegalStateException("Unable to initialise the hub table", error);
        }
    }

    public State read(String workspace) {
        try (Connection connection = database.getConnection()) {
            return lookup(connection, workspace).state();
        } catch (SQLException | JsonProcessingException error) {
            throw new IllegalStateException("Unable to read the workspace hub", error);
        }
    }

    public void update(String workspace, Consumer<State> change) {
        try (Connection connection = database.getConnection()) {
            for (int attempt = 0; attempt < 12; attempt++) {
                Revision previous = lookup(connection, workspace);
                change.accept(previous.state());
                if (save(connection, workspace, previous)) {
                    return;
                }
            }
        } catch (SQLException | JsonProcessingException error) {
            throw new IllegalStateException("Unable to update the workspace hub", error);
        }
        throw new HubProblem(409, "The workspace changed concurrently. Try again.");
    }

    private Revision lookup(Connection connection, String workspace) throws SQLException, JsonProcessingException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT revision, document FROM module5_workspace_hub WHERE workspace_id = ?")) {
            statement.setString(1, workspace);
            try (ResultSet rows = statement.executeQuery()) {
                if (rows.next()) {
                    return new Revision(rows.getLong(1), json.readValue(rows.getString(2), State.class));
                }
            }
        }
        return new Revision(-1, State.empty());
    }

    private boolean save(Connection connection, String workspace, Revision previous)
            throws SQLException, JsonProcessingException {
        String document = json.writeValueAsString(previous.state());
        if (previous.version() == -1) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO module5_workspace_hub (workspace_id, revision, document) VALUES (?, 0, ?)")) {
                statement.setString(1, workspace);
                statement.setString(2, document);
                return statement.executeUpdate() == 1;
            } catch (SQLException error) {
                if ("23505".equals(error.getSQLState())) {
                    return false;
                }
                throw error;
            }
        }
        try (PreparedStatement statement = connection.prepareStatement("""
                UPDATE module5_workspace_hub SET document = ?, revision = revision + 1
                WHERE workspace_id = ? AND revision = ?
                """)) {
            statement.setString(1, document);
            statement.setString(2, workspace);
            statement.setLong(3, previous.version());
            return statement.executeUpdate() == 1;
        }
    }
}
