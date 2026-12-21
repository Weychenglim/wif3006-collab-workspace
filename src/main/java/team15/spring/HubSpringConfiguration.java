package team15.spring;

import com.fasterxml.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import team15.hub.HubDirectory;
import team15.hub.HubHttp;
import team15.hub.HubService;
import team15.hub.JdbcHubStore;
import team15.hub.NotificationDispatcher;
import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class HubSpringConfiguration {
    @Bean
    NotificationDispatcher inAppPollDispatcher() {
        return NotificationDispatcher.inApp("In-app", "New team poll · ");
    }

    @Bean
    JdbcHubStore hubStore(DataSource database, ObjectMapper json) {
        return new JdbcHubStore(database, json);
    }

    @Bean
    HubService hubService(JdbcHubStore store, HubDirectory directory, NotificationDispatcher dispatcher) {
        return new HubService(store, directory, HubService.fixed(dispatcher), Clock.systemUTC());
    }

    @Bean
    HubHttp hubHttp(HubService service, ObjectMapper json) {
        return new HubHttp(service, json);
    }

    @Bean
    SpringHubController springHubController(HubHttp http, SpringHubController.Identity identity) {
        return new SpringHubController(http, identity);
    }
}
