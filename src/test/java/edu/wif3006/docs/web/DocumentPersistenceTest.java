package edu.wif3006.docs.web;

import static edu.wif3006.docs.SharedDocument.Access.*;
import static org.junit.jupiter.api.Assertions.*;

import edu.wif3006.CollabWorkspaceApplication;
import edu.wif3006.docs.DocumentHub;
import edu.wif3006.docs.DocumentRefused;
import edu.wif3006.docs.SharedDocument;
import edu.wif3006.docs.SharedDocument.State;
import edu.wif3006.docs.web.JdbcDocumentStore.DocKey;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

class DocumentPersistenceTest {
    private static final String WS = "test-ws";
    private static final DocKey KEY = new DocKey(WS, "spec");
    @TempDir Path directory;

    private final DocumentHub hub = new DocumentHub(Set.of("amy", "ben", "cam"), Set.of("amy"),
            Clock.fixed(Instant.parse("2026-12-11T02:00:00Z"), ZoneOffset.UTC));

    @Test
    void restartKeepsVersionsPermissionsCommentsAndWorkflow() {
        State saved;
        try (var instance = start()) {
            JdbcDocumentStore store = instance.getBean(JdbcDocumentStore.class);
            store.insert(WS, hub.create("ben", "spec", "Spec", "one").state());
            change(store, doc -> doc.edit("ben", 1, "Spec v2", "two"));
            change(store, doc -> doc.share("ben", "cam", EDIT));
            change(store, doc -> doc.addComment("cam", "Add a diagram"));
            change(store, doc -> doc.submit("cam"));
            change(store, doc -> doc.reject("amy", "Needs diagram"));
            change(store, doc -> doc.resolveComment("ben", 1, true));
            saved = store.read(KEY).orElseThrow();
        }
        try (var instance = start()) {
            State reloaded = instance.getBean(JdbcDocumentStore.class).read(KEY).orElseThrow();

            assertEquals(saved, reloaded);
            assertEquals(2, reloaded.versions().size());
            assertEquals(SharedDocument.Status.DRAFT, reloaded.status());
            assertEquals("Needs diagram", reloaded.workflow().get(1).reason());
            assertTrue(reloaded.comments().get(0).resolved());
            assertEquals(2, reloaded.nextCommentId());
        }
    }

    @Test
    void deleteRemovesDocumentAndItsHistory() {
        try (var instance = start()) {
            JdbcDocumentStore store = instance.getBean(JdbcDocumentStore.class);
            store.insert(WS, hub.create("ben", "spec", "Spec", "").state());
            change(store, doc -> doc.addComment("ben", "note"));

            assertThrows(DocumentRefused.class, () -> store.delete(KEY, state -> hub.delete("cam", "spec")));
            assertTrue(store.read(KEY).isPresent());
            assertTrue(store.delete(KEY, state -> hub.delete("ben", "spec")));
            assertTrue(store.read(KEY).isEmpty());
            assertFalse(store.delete(KEY, state -> {}));
        }
    }

    @Test
    void concurrentSavesFromSameRevisionLetOnlyOneThrough() throws Exception {
        try (var instance = start()) {
            JdbcDocumentStore store = instance.getBean(JdbcDocumentStore.class);
            store.insert(WS, hub.create("ben", "spec", "Spec", "").state());
            var ready = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(2);
            List<Future<String>> results = new ArrayList<>();
            for (String text : List.of("first", "second")) {
                Callable<String> save = () -> {
                    ready.await();
                    try {
                        change(store, doc -> doc.edit("ben", 1, "Spec", text));
                        return "saved";
                    } catch (DocumentRefused refused) {
                        return refused.reason().name();
                    }
                };
                results.add(pool.submit(save));
            }
            ready.countDown();
            List<String> outcomes = new ArrayList<>();
            for (Future<String> result : results) {
                outcomes.add(result.get());
            }
            pool.shutdown();

            assertTrue(outcomes.containsAll(List.of("saved", "DOCUMENT_CHANGED")));
            assertEquals(2, store.read(KEY).orElseThrow().versions().size());
        }
    }

    private void change(JdbcDocumentStore store, Consumer<SharedDocument> action) {
        store.update(KEY, state -> {
            SharedDocument doc = hub.restore(state);
            action.accept(doc);
            return doc.state();
        }).orElseThrow();
    }

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(CollabWorkspaceApplication.class)
                .web(WebApplicationType.NONE)
                .run("--spring.main.banner-mode=off", "--spring.datasource.url=jdbc:h2:file:" +
                        directory.resolve("docs").toString().replace('\\', '/') + ";WRITE_DELAY=0");
    }
}
