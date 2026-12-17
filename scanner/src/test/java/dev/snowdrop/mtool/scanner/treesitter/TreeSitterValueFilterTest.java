package dev.snowdrop.mtool.scanner.treesitter;

import dev.snowdrop.mtool.model.analyze.match.AnnotationMatch;
import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.parser.Query;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Queries of the tree-sitter scanner which filter by value ({@code find java.<symbol> is 'X'}), issue #472 (F1).
 */
class TreeSitterValueFilterTest {

    @TempDir
    static Path appDir;

    private static final TreeSitterQueryScanner scanner = new TreeSitterQueryScanner();

    @BeforeAll
    static void createApplication() throws IOException {
        source("com/example/web/TaskController.java", """
                package com.example.web;

                import org.springframework.scheduling.annotation.Scheduled;
                import org.springframework.web.bind.annotation.RestController;

                @RestController
                public class TaskController {

                    @Scheduled(fixedRate = 1000)
                    void tick() {
                    }
                }
                """);
        source("com/example/web/FqnController.java", """
                package com.example.web;

                @org.springframework.stereotype.Controller
                public class FqnController {
                }
                """);
        source("com/example/jobs/QuarkusJob.java", """
                package com.example.jobs;

                import io.quarkus.scheduler.Scheduled;

                public class QuarkusJob {

                    @Scheduled(every = "1s")
                    void run() {
                    }
                }
                """);
        source("com/example/model/Task.java", """
                package com.example.model;

                import jakarta.persistence.*;

                @Entity
                public class Task {
                }
                """);
        source("com/example/model/LegacyTask.java", """
                package com.example.model;

                import javax.persistence.Entity;

                @Entity
                public class LegacyTask {
                }
                """);
        source("com/example/messaging/Listener.java", """
                package com.example.messaging;

                import org.springframework.kafka.annotation.KafkaListener;

                import static org.springframework.kafka.support.KafkaHeaders.TOPIC;

                public class Listener {

                    @KafkaListener(topics = "tasks")
                    void on(String message) {
                    }
                }
                """);
        source("com/example/messaging/WildcardListener.java", """
                package com.example.messaging;

                import org.springframework.kafka.annotation.*;
                import org.springframework.kafkaesque.Novel;

                public class WildcardListener {
                }
                """);
        source("com/example/config/SecurityConfig.java", """
                package com.example.config;

                public class SecurityConfig {
                }
                """);
        source("com/example/legacy/SecurityConfig.java", """
                package com.example.legacy;

                public class SecurityConfig {
                }
                """);
        source("com/example/repo/TaskRepository.java", """
                package com.example.repo;

                import com.example.model.Task;
                import org.springframework.data.jpa.repository.JpaRepository;

                public interface TaskRepository extends JpaRepository<Task, Long> {
                }
                """);
        source("com/example/repo/Auditable.java", """
                package com.example.repo;

                public interface Auditable {
                }
                """);
    }

    private static void source(String relativePath, String content) throws IOException {
        Path file = appDir.resolve("src/main/java").resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private static List<Result> scan(String symbol, String value) {
        Config config = new Config(appDir.toString(), null, null, null, false, null, "treesitter", null);
        return scanner.scansCodeFor(config, new Query("java", symbol, "find", Map.of("name", value)));
    }

    private static List<AnnotationMatch> annotations(String value) {
        return scan("annotation", value).stream().map(r -> (AnnotationMatch) r.result()).toList();
    }

    private static List<String> texts(String symbol, String value) {
        return scan(symbol, value).stream().map(r -> r.result().toString()).toList();
    }

    private static boolean inFile(String result, String fileName) {
        return result.contains(fileName);
    }

    // --- D1: what the scanner supports ---------------------------------------------------------------------------

    @Nested
    class Supports {

        @ParameterizedTest
        @ValueSource(strings = { "annotation", "import", "class", "interface" })
        void findWithValue(String symbol) {
            assertTrue(scanner.supports(new Query("java", symbol, "find", Map.of("name", "X"))));
        }

        @ParameterizedTest
        @ValueSource(strings = { "annotation", "import", "class", "interface" })
        void valueWithoutFind(String symbol) {
            assertTrue(scanner.supports(new Query("java", symbol, "", Map.of("name", "X"))));
        }

        @ParameterizedTest
        @ValueSource(strings = { "annotation", "import", "class", "interface" })
        void findAllStillSupported(String symbol) {
            assertTrue(scanner.supports(new Query("java", symbol, "find all", Map.of())));
        }

        @ParameterizedTest
        @ValueSource(strings = { "annotation", "import", "class", "interface" })
        void findWithoutValueIsAmbiguous(String symbol) {
            assertFalse(scanner.supports(new Query("java", symbol, "find", Map.of())));
        }

        @Test
        void valueOnASymbolWithoutFilteringIsNotSupported() {
            // properties and html have no filter by value: they would return everything
            assertFalse(scanner.supports(new Query("properties", "", "find", Map.of("name", "server.port"))));
            assertFalse(scanner.supports(new Query("html", "", "find", Map.of("name", "html"))));
        }
    }

    // --- D2: annotations -----------------------------------------------------------------------------------------

    @Nested
    class Annotations {

        @Test
        void simpleName() {
            List<AnnotationMatch> found = annotations("RestController");
            assertEquals(1, found.size());
            assertTrue(found.get(0).location().file().endsWith("TaskController.java"));
        }

        @Test
        void simpleNameWithAt() {
            assertEquals(1, annotations("@RestController").size());
        }

        @Test
        void simpleNameIsNotAPrefix() {
            // 'Controller' must not match @RestController, only the FQN-written @Controller of FqnController
            List<AnnotationMatch> found = annotations("Controller");
            assertEquals(1, found.size());
            assertTrue(found.get(0).location().file().endsWith("FqnController.java"));
        }

        @Test
        void simpleNameMatchesEveryFramework() {
            // Spring and Quarkus @Scheduled
            assertEquals(2, annotations("Scheduled").size());
        }

        @Test
        void fqnNeedsTheImport() {
            List<AnnotationMatch> found = annotations("org.springframework.scheduling.annotation.Scheduled");
            assertEquals(1, found.size());
            assertTrue(found.get(0).location().file().endsWith("TaskController.java"));
        }

        @Test
        void fqnWithAWildcardImport() {
            List<AnnotationMatch> found = annotations("jakarta.persistence.Entity");
            assertEquals(1, found.size());
            assertTrue(found.get(0).location().file().endsWith("Task.java"));
        }

        @Test
        void fqnSeparatesJavaxFromJakarta() {
            List<AnnotationMatch> found = annotations("javax.persistence.Entity");
            assertEquals(1, found.size());
            assertTrue(found.get(0).location().file().endsWith("LegacyTask.java"));
        }

        @Test
        void fqnWrittenInTheCode() {
            List<AnnotationMatch> found = annotations("org.springframework.stereotype.Controller");
            assertEquals(1, found.size());
            assertTrue(found.get(0).location().file().endsWith("FqnController.java"));
        }

        @Test
        void fqnWrittenInTheCodeKeepsItsSimpleName() {
            // parseAnnotationNode only reads 'identifier' children: an annotation written with its FQN
            // ('scoped_identifier') must not get an empty name
            List<AnnotationMatch> found = annotations("org.springframework.stereotype.Controller");
            assertEquals(1, found.size());
            assertEquals("Controller", found.get(0).name());
        }

        @Test
        void findAllKeepsTheSimpleNameOfAnAnnotationWrittenWithItsFqn() {
            // Independent of the filter: parseAnnotationNode only reads 'identifier' children, while an annotation
            // written with its FQN has a 'scoped_identifier'
            Config config = new Config(appDir.toString(), null, null, null, false, null, "treesitter", null);
            List<AnnotationMatch> found = scanner.scansCodeFor(config, new Query("java", "annotation", "find all", Map.of()))
                    .stream().map(r -> (AnnotationMatch) r.result())
                    .filter(a -> a.location().file().endsWith("FqnController.java")).toList();
            assertEquals(1, found.size());
            assertEquals("Controller", found.get(0).name());
        }

        @Test
        void unknownAnnotation() {
            assertTrue(annotations("Transactional").isEmpty());
        }
    }

    // --- D3: imports ---------------------------------------------------------------------------------------------

    @Nested
    class Imports {

        @Test
        void exactAlsoMatchesAWildcardImportOfItsPackage() {
            List<String> found = texts("import", "org.springframework.kafka.annotation.KafkaListener");
            assertEquals(2, found.size(), found.toString());
            assertTrue(found.stream().anyMatch(r -> inFile(r, "Listener.java") && !inFile(r, "WildcardListener.java")));
            assertTrue(found.stream().anyMatch(r -> inFile(r, "WildcardListener.java")));
        }

        @Test
        void prefixIncludesTheSubpackages() {
            // KafkaListener (kafka.annotation), the static import (kafka.support) and the wildcard (kafka.annotation.*)
            List<String> found = texts("import", "org.springframework.kafka.*");
            assertEquals(3, found.size(), found.toString());
        }

        @Test
        void prefixStopsAtThePackageBoundary() {
            List<String> found = texts("import", "org.springframework.kafka.*");
            assertTrue(found.stream().noneMatch(r -> r.contains("kafkaesque")), found.toString());
        }

        @Test
        void staticImport() {
            List<String> found = texts("import", "org.springframework.kafka.support.KafkaHeaders.TOPIC");
            assertEquals(1, found.size(), found.toString());
        }

        @Test
        void unknownImport() {
            assertTrue(texts("import", "org.springframework.amqp.*").isEmpty());
        }
    }

    // --- D4: classes and interfaces ------------------------------------------------------------------------------

    @Nested
    class Types {

        @Test
        void classBySimpleName() {
            assertEquals(2, texts("class", "SecurityConfig").size());
        }

        @Test
        void classByFqn() {
            List<String> found = texts("class", "com.example.config.SecurityConfig");
            assertEquals(1, found.size(), found.toString());
            assertTrue(found.get(0).contains("com/example/config/"), found.toString());
        }

        @Test
        void classDoesNotMatchAnInterface() {
            assertTrue(texts("class", "TaskRepository").isEmpty());
        }

        @Test
        void interfaceBySimpleName() {
            assertEquals(1, texts("interface", "TaskRepository").size());
        }

        @Test
        void interfaceByFqn() {
            assertEquals(1, texts("interface", "com.example.repo.TaskRepository").size());
        }

        @Test
        void interfaceInAnotherPackage() {
            assertTrue(texts("interface", "com.example.model.TaskRepository").isEmpty());
        }
    }
}
