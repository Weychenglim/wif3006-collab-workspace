package edu.wif3006.auth.web;

import edu.wif3006.CollabWorkspaceApplication;
import edu.wif3006.auth.AuthRefused;
import edu.wif3006.auth.AuthWorkspaceHub.Session;
import edu.wif3006.auth.Role;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static edu.wif3006.auth.AuthRefused.Reason.INVITE_EXHAUSTED;
import static org.junit.jupiter.api.Assertions.*;

class AuthPersistenceTest {
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);
    @TempDir Path directory;
    private final String schema = "auth_" + UUID.randomUUID().toString().replace("-", "");

    @Test
    void restartPreservesUsersWorkspacesRolesInvitesSessionsAndActivityLog() {
        String token;
        String inviteCode;
        try (var app = start()) {
            JdbcAuthStore store = app.getBean(JdbcAuthStore.class);
            var outcome = store.mutate(FIXED, hub -> {
                hub.register("u1", "zoe", "zoe@collab.local", "Zoe Lim", "secret123");
                hub.register("u2", "eli", "eli@collab.local", "Eli Tan", "secret123");
                hub.createWorkspace("u1", "ws-persist", "Persistence Lab");
                var invite = hub.createInvite("u1", "ws-persist", Role.MEMBER, 2, Duration.ofHours(4));
                hub.joinByInvite("u2", invite.code());
                hub.changeRole("u1", "ws-persist", "u2", Role.ADMIN);
                Session session = hub.login("zoe", "secret123");
                return List.of(session.token(), invite.code());
            });
            token = outcome.get(0);
            inviteCode = outcome.get(1);
        }

        try (var app = start()) {
            JdbcAuthStore store = app.getBean(JdbcAuthStore.class);
            store.read(FIXED, hub -> {
                assertEquals("u1", hub.authenticate(token).userId());
                var ws = hub.getWorkspace("u2", "ws-persist");
                assertEquals(Role.ADMIN, ws.membershipOf("u2").orElseThrow().role());
                assertEquals(1, hub.findInvite(inviteCode).orElseThrow().usedCount());
                assertEquals(5, hub.activityLog("u1", "ws-persist", null, null, null, null).size());
                return null;
            });
        }
    }

    @Test
    void concurrentInviteRedemptionEnforcesMaxUses() throws Exception {
        try (var app = start()) {
            JdbcAuthStore store = app.getBean(JdbcAuthStore.class);
            String code = store.mutate(FIXED, hub -> {
                hub.register("owner", "owner", "owner@collab.local", "Owner", "secret123");
                hub.register("p1", "p1", "p1@collab.local", "Player 1", "secret123");
                hub.register("p2", "p2", "p2@collab.local", "Player 2", "secret123");
                hub.createWorkspace("owner", "ws-race", "Race Check");
                return hub.createInvite("owner", "ws-race", Role.MEMBER, 1, Duration.ofHours(1)).code();
            });

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(2);
            try {
                Future<String> f1 = pool.submit(redeem(store, "p1", code, ready, go));
                Future<String> f2 = pool.submit(redeem(store, "p2", code, ready, go));
                ready.await();
                go.countDown();

                List<String> results = List.of(f1.get(), f2.get());
                assertEquals(1, results.stream().filter("OK"::equals).count());
                assertEquals(1, results.stream().filter(INVITE_EXHAUSTED.name()::equals).count());
            } finally {
                pool.shutdownNow();
            }
        }
    }

    private static Callable<String> redeem(JdbcAuthStore store, String userId, String code,
                                           CountDownLatch ready, CountDownLatch go) {
        return () -> {
            ready.countDown();
            go.await();
            try {
                store.mutate(FIXED, hub -> hub.joinByInvite(userId, code));
                return "OK";
            } catch (AuthRefused refused) {
                return refused.reason().name();
            }
        };
    }

    private ConfigurableApplicationContext start() {
        String postgresUrl = System.getenv("KANBAN_TEST_POSTGRES_URL");
        List<String> args;
        if (postgresUrl == null || postgresUrl.isBlank()) {
            args = List.of("--spring.main.banner-mode=off", "--spring.datasource.url=jdbc:h2:file:"
                    + directory.resolve("auth-db").toString().replace('\\', '/') + ";WRITE_DELAY=0");
        } else {
            args = List.of("--spring.main.banner-mode=off",
                    "--spring.datasource.url=" + postgresUrl + (postgresUrl.contains("?") ? "&" : "?")
                            + "currentSchema=" + schema,
                    "--spring.flyway.schemas=" + schema);
        }
        return new SpringApplicationBuilder(CollabWorkspaceApplication.class)
                .web(WebApplicationType.NONE)
                .run(args.toArray(String[]::new));
    }
}
