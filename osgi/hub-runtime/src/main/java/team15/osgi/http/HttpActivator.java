package team15.osgi.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.h2.jdbcx.JdbcDataSource;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;
import team15.hub.*;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.regex.Pattern;

public final class HttpActivator implements BundleActivator {
    private static final Pattern ROUTE = Pattern.compile("^/api/workspaces/([^/]+)/hub(/.*)?$");
    private static final Map<String, String> ASSETS = Map.of(
            "/api/hub/index.html", "text/html; charset=utf-8",
            "/api/hub/hub.js", "text/javascript; charset=utf-8",
            "/api/hub/demo.js", "text/javascript; charset=utf-8",
            "/api/hub/hub.css", "text/css; charset=utf-8");

    private HttpServer server;
    private ExecutorService requests;

    @Override
    public void start(BundleContext context) throws IOException {
        ObjectMapper json = new ObjectMapper();
        JdbcDataSource database = new JdbcDataSource();
        database.setURL(System.getProperty("hub.db", "jdbc:h2:file:./data/osgi-hub"));
        HubService service = new HubService(new JdbcHubStore(database, json), new DemoDirectory(),
                registryResolver(context), Clock.systemUTC());
        HubHttp hub = new HubHttp(service, json);
        int port = Integer.getInteger("hub.port", 8076);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        requests = Executors.newFixedThreadPool(8);
        server.setExecutor(requests);
        server.createContext("/", exchange -> handle(exchange, hub, json));
        server.start();
        System.out.println("Apache Felix OSGi · http://127.0.0.1:" + server.getAddress().getPort() + "/api/hub/index.html");
    }

    @Override
    public void stop(BundleContext context) {
        if (server != null) {
            server.stop(1);
        }
        if (requests != null) {
            requests.shutdownNow();
        }
    }

    private static DispatcherResolver registryResolver(BundleContext context) {
        return new DispatcherResolver() {
            @Override
            public <T> T use(Function<NotificationDispatcher, T> action) {
                ServiceReference<NotificationDispatcher> reference = context.getServiceReference(NotificationDispatcher.class);
                if (reference == null) {
                    return action.apply(null);
                }
                try {
                    return action.apply(context.getService(reference));
                } finally {
                    context.ungetService(reference);
                }
            }
        };
    }

    private static void handle(HttpExchange exchange, HubHttp hub, ObjectMapper json) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("GET".equals(method) && ASSETS.containsKey(path)) {
                try (var asset = HubService.class.getResourceAsStream("/static" + path.substring(4))) {
                    if (asset == null) {
                        send(exchange, 404, "text/plain", "Asset unavailable".getBytes(StandardCharsets.UTF_8));
                    } else {
                        send(exchange, 200, ASSETS.get(path), asset.readAllBytes());
                    }
                }
                return;
            }
            if ("GET".equals(method) && "/api/runtime".equals(path)) {
                send(exchange, 200, "text/plain; charset=utf-8", "Apache Felix OSGi".getBytes(StandardCharsets.UTF_8));
                return;
            }
            var route = ROUTE.matcher(path);
            HubHttp.Response response;
            if (!route.matches()) {
                response = new HubHttp.Response(404, Map.of("message", "Hub route not found."));
            } else {
                String actor = exchange.getRequestHeaders().getFirst(DemoDirectory.ACTOR_HEADER);
                if (actor == null) {
                    response = new HubHttp.Response(401, Map.of("message", "Choose a demo member."));
                } else {
                    try {
                        response = hub.handle(method, route.group(2), route.group(1), actor, exchange.getRequestBody());
                    } catch (RuntimeException failure) {
                        System.err.println("Hub request failed: " + failure.getMessage());
                        response = new HubHttp.Response(500, Map.of("message", "The hub could not complete the request."));
                    }
                }
            }
            byte[] body = response.payload() == null ? new byte[0] : json.writeValueAsBytes(response.payload());
            send(exchange, response.status(), "application/json; charset=utf-8", body);
        }
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, status == 204 ? -1 : body.length);
        if (status != 204) {
            exchange.getResponseBody().write(body);
        }
    }
}
