package team15.hub;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static team15.hub.HubModels.*;

public final class HubHttp {
    public record Response(int status, Object payload) {}
    private static final int BODY_LIMIT = 16384;

    private final HubService hub;
    private final ObjectMapper json;

    public HubHttp(HubService hub, ObjectMapper json) {
        this.hub = hub;
        this.json = json;
    }

    public Response handle(String method, String path, String workspace, String actor, InputStream body)
            throws IOException {
        try {
            return route(method, path == null ? "" : path, workspace, actor, body);
        } catch (HubProblem problem) {
            return new Response(problem.status(), Map.of("message", problem.getMessage()));
        } catch (JsonProcessingException invalid) {
            return new Response(400, Map.of("message", "Provide a valid JSON request."));
        }
    }

    private Response route(String method, String path, String workspace, String actor, InputStream body)
            throws IOException {
        switch (method + " " + path) {
            case "GET ", "GET /":
                return new Response(200, hub.dashboard(workspace, actor));
            case "POST /polls":
                return new Response(201, Map.of("id", hub.publish(workspace, actor, decode(body, CreatePoll.class))));
            case "PUT /mute":
                hub.mute(workspace, actor, decode(body, Mute.class));
                return new Response(204, null);
            case "PUT /alerts/read":
                hub.markRead(workspace, actor, null);
                return new Response(204, null);
            default:
                return byId(method, path, workspace, actor, body);
        }
    }

    private Response byId(String method, String path, String workspace, String actor, InputStream body)
            throws IOException {
        List<String> segments = List.of(path.split("/", -1));
        if (segments.size() != 4 || !segments.get(0).isEmpty() || segments.get(2).isEmpty()) {
            throw new HubProblem(404, "Hub route not found.");
        }
        String id = segments.get(2);
        switch (method + " " + segments.get(1) + "/" + segments.get(3)) {
            case "PUT polls/vote" -> hub.vote(workspace, actor, id, decode(body, Vote.class));
            case "PUT polls/close" -> hub.close(workspace, actor, id);
            case "PUT alerts/read" -> hub.markRead(workspace, actor, id);
            default -> throw new HubProblem(404, "Hub route not found.");
        }
        return new Response(204, null);
    }

    private <T> T decode(InputStream stream, Class<T> type) throws IOException {
        byte[] input = stream.readNBytes(BODY_LIMIT + 1);
        if (input.length > BODY_LIMIT) {
            throw new HubProblem(413, "Hub request body is too large.");
        }
        return json.readValue(input, type);
    }
}
