package team15.spring;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import team15.hub.HubHttp;
import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/workspaces/{workspace}/hub")
public final class SpringHubController {
    @FunctionalInterface
    public interface Identity {
        String memberId(HttpServletRequest request);
    }

    private final HubHttp http;
    private final Identity identity;

    public SpringHubController(HubHttp http, Identity identity) {
        this.http = http;
        this.identity = identity;
    }

    @RequestMapping({"", "/{*operation}"})
    public ResponseEntity<Object> dispatch(@PathVariable("workspace") String workspace,
                                            @PathVariable(value = "operation", required = false) String path,
                                            HttpServletRequest request) throws IOException {
        String actor = identity.memberId(request);
        if (actor == null) {
            return ResponseEntity.status(401).cacheControl(CacheControl.noStore())
                    .body(Map.of("message", "Authentication is required."));
        }
        HubHttp.Response response = http.handle(request.getMethod(), path, workspace, actor, request.getInputStream());
        return ResponseEntity.status(response.status()).cacheControl(CacheControl.noStore()).body(response.payload());
    }
}
