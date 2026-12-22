package dev.snowdrop.mtool.mcp.plan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.MapTo;
import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.PlanQuery;
import dev.snowdrop.mtool.mcp.plan.PlanLoader.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanLoaderTest {

    @TempDir
    Path dir;

    private Path write(String name, String content) throws IOException {
        return Files.writeString(dir.resolve(name), content);
    }

    /** The message of the error thrown when loading the plan, without the "Invalid plan file <path>: " prefix. */
    private String error(String content) throws IOException {
        Path plan = write("plan.yml", content);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> PlanLoader.load(plan));
        String prefix = "Invalid plan file " + plan + ": ";
        assertTrue(e.getMessage().startsWith(prefix), e.getMessage());
        return e.getMessage().substring(prefix.length());
    }

    @Test
    void isPlanFile() {
        assertTrue(PlanLoader.isPlanFile("plans/java-app.yml"));
        assertTrue(PlanLoader.isPlanFile(" /tmp/plan.YAML "));
        assertTrue(PlanLoader.isPlanFile("plan.json"));
        assertFalse(PlanLoader.isPlanFile("java class all;properties all"));
        assertFalse(PlanLoader.isPlanFile(null));
    }

    @Test
    void loadYamlPlan() throws IOException {
        AnalyzePlan plan = PlanLoader.load(write("plan.yml", """
                name: Spring Boot app
                scanner: treesitter
                precondition: find all java.class
                queries:
                  - id: java-classes
                    query: find all java.class
                  - id: spring-dependencies
                    description: Dependencies of the project
                    query: find all pom.dependency
                    scanner: maven
                """));
        assertEquals("Spring Boot app", plan.name());
        assertEquals("treesitter", plan.scanner());
        assertEquals("find all java.class", plan.precondition());
        assertEquals(List.of(
                new PlanQuery("java-classes", "find all java.class", null, null),
                new PlanQuery("spring-dependencies", "find all pom.dependency", "Dependencies of the project", "maven")),
                plan.queries());
    }

    @Test
    void loadJsonPlan() throws IOException {
        AnalyzePlan plan = PlanLoader.load(write("plan.json", """
                {"name": "json", "queries": [{"id": "java-classes", "query": "find all java.class"}]}
                """));
        assertEquals("json", plan.name());
        assertNull(plan.scanner());
        assertNull(plan.precondition());
        assertEquals(List.of(new PlanQuery("java-classes", "find all java.class", null, null)), plan.queries());
    }

    @Test
    void planFileNotFound() {
        Path missing = dir.resolve("missing.yml");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> PlanLoader.load(missing));
        assertEquals("Plan file not found: " + missing, e.getMessage());
    }

    @Test
    void queriesWithoutIdAreRejected() throws IOException {
        // The plain strings of the former plans
        assertEquals("query #1 (find all java.class) must be an object with an 'id' and a 'query', e.g. "
                + "'- {id: java-classes, query: find all java.class}'", error("""
                        name: former plan
                        queries:
                          - find all java.class
                        """));
        assertEquals("query #2 has no 'id'", error("""
                queries:
                  - {id: java-classes, query: find all java.class}
                  - {query: find all java.interface}
                """));
    }

    @Test
    void queryWithoutQueryIsRejected() throws IOException {
        assertEquals("query #1 'java-classes' has no 'query'", error("""
                queries:
                  - id: java-classes
                """));
    }

    @Test
    void idMustBeKebabCase() throws IOException {
        for (String id : List.of("Java-Classes", "java_classes", "java classes", "-java", "java-")) {
            assertTrue(error("queries:\n  - {id: '" + id + "', query: find all java.class}\n")
                    .endsWith(": the id must be in kebab-case (lowercase letters, digits and '-'), e.g. "
                            + "'spring-dependencies'"),
                    id);
        }
    }

    @Test
    void idMustBeUnique() throws IOException {
        assertEquals("query #2 'java-classes': the id is already used by another query", error("""
                queries:
                  - {id: java-classes, query: find all java.class}
                  - {id: java-classes, query: find all java.interface}
                """));
    }

    @Test
    void preconditionIdIsReserved() throws IOException {
        assertEquals("query #1 'precondition': the id 'precondition' is reserved for the precondition", error("""
                queries:
                  - {id: precondition, query: find all java.class}
                """));
    }

    @Test
    void unknownScannerIsRejected() throws IOException {
        assertEquals(
                "plan: unknown scanner 'tree-sitter', use one of [openrewrite, maven, file-search, treesitter, application]",
                error("""
                        scanner: tree-sitter
                        queries:
                          - {id: java-classes, query: find all java.class}
                        """));
        assertEquals(
                "query #1 'deps': unknown scanner 'mavne', use one of [openrewrite, maven, file-search, treesitter, application]",
                error("""
                        queries:
                          - {id: deps, query: find all pom.dependency, scanner: mavne}
                        """));
    }

    @Test
    void unknownFieldIsRejected() throws IOException {
        // e.g. a typo
        assertTrue(error("""
                queries:
                  - {id: java-classes, querry: find all java.class}
                """).startsWith("Unrecognized field \"querry\""));
    }

    @Test
    void planWithoutQueriesIsRejected() throws IOException {
        assertEquals("the plan has no queries", error("name: empty\n"));
        assertEquals("the plan has no queries", error("name: empty\nqueries: []\n"));
    }

    @Test
    void preconditionMustBeParsable() throws IOException {
        assertEquals("the precondition cannot be parsed with the query language: not a query !", error("""
                precondition: not a query !
                queries:
                  - {id: java-classes, query: find all java.class}
                """));
    }

    @Test
    void queryWhichCannotBeParsedIsNotAPlanError() throws IOException {
        // Reported as an invalid query in the analyze report, as the inline queries
        AnalyzePlan plan = PlanLoader.load(write("plan.yml", """
                queries:
                  - {id: bad, query: not a query !}
                """));
        assertEquals("not a query !", plan.queries().get(0).query());
    }

    @Test
    void preconditionWithLowercaseOperatorIsRejected() throws IOException {
        // 'and' is not an operator: the parser must not drop the end of the precondition
        Path plan = write("plan.yml", """
                precondition: find application.framework is 'spring-boot' and find all java.class
                queries:
                  - {id: java-classes, query: find all java.class}
                """);
        assertThrows(IllegalArgumentException.class, () -> PlanLoader.load(plan));
    }

    @Test
    void preconditionWithTrailingTextIsRejected() throws IOException {
        Path plan = write("plan.yml", """
                precondition: find all java.class garbage here
                queries:
                  - {id: java-classes, query: find all java.class}
                """);
        assertThrows(IllegalArgumentException.class, () -> PlanLoader.load(plan));
    }

    // F2 of #472: mapTo turns the matches of a query into the value of a field of migration-spec.yaml

    @Test
    void loadPlanWithMapTo() throws IOException {
        AnalyzePlan plan = PlanLoader.load(write("plan.yml", """
                queries:
                  - id: spring-kafka
                    query: find java.import is 'org.springframework.kafka.*'
                    mapTo:
                      - from: exists
                        to: detected_features.spring_kafka
                  - id: spring-boot-version
                    query: find application.framework.version is 'spring-boot'
                    scanner: application
                    mapTo:
                      - from: result.version
                        to: source_technology.spring_boot_version
                  - id: components
                    query: find java.annotation is 'Service'
                    mapTo:
                      - {from: complexity, to: metadata.complexity}
                      - {from: count, to: metadata.components}
                  - id: java-classes
                    query: find all java.class
                """));
        assertEquals(List.of(new MapTo("exists", "detected_features.spring_kafka")), plan.queries().get(0).mapTo());
        assertEquals(List.of(new MapTo("result.version", "source_technology.spring_boot_version")),
                plan.queries().get(1).mapTo());
        assertEquals(List.of(new MapTo("complexity", "metadata.complexity"), new MapTo("count", "metadata.components")),
                plan.queries().get(2).mapTo());
        // No mapTo: an empty list, the query only adds its matches to the report
        assertEquals(List.of(), plan.queries().get(3).mapTo());
    }

    @Test
    void mapToWithoutFromOrToIsRejected() throws IOException {
        assertEquals("query #1 'spring-kafka': mapTo #1 has no 'from'", error("""
                queries:
                  - id: spring-kafka
                    query: find java.import is 'org.springframework.kafka.*'
                    mapTo:
                      - to: detected_features.spring_kafka
                """));
        assertEquals("query #1 'spring-kafka': mapTo #1 has no 'to'", error("""
                queries:
                  - id: spring-kafka
                    query: find java.import is 'org.springframework.kafka.*'
                    mapTo:
                      - from: exists
                """));
    }

    @Test
    void unknownFromIsRejected() throws IOException {
        for (String from : List.of("exist", "version", "result", "result.", "result..version", "matches.version")) {
            assertEquals("query #1 'spring-kafka': mapTo #1: unknown 'from' '" + from + "', use exists, count, "
                    + "complexity or the path of a field of the match, e.g. result.version", error("""
                            queries:
                              - id: spring-kafka
                                query: find java.import is 'org.springframework.kafka.*'
                                mapTo:
                                  - {from: '%s', to: detected_features.spring_kafka}
                            """.formatted(from)), from);
        }
    }

    @Test
    void toMustBeADottedPath() throws IOException {
        for (String to : List.of("Detected_Features.spring_kafka", "detected_features/spring_kafka",
                "detected-features.spring-kafka", ".spring_kafka", "detected_features.")) {
            assertEquals("query #1 'spring-kafka': mapTo #1: the 'to' '" + to + "' must be a path of "
                    + "migration-spec.yaml in snake_case, e.g. detected_features.spring_kafka", error("""
                            queries:
                              - id: spring-kafka
                                query: find java.import is 'org.springframework.kafka.*'
                                mapTo:
                                  - {from: exists, to: '%s'}
                            """.formatted(to)), to);
        }
    }

    @Test
    void toMustBeUnique() throws IOException {
        // Two queries cannot write the same field: one value would silently replace the other
        assertEquals("query #2 'kafka-listeners': mapTo #1: 'detected_features.spring_kafka' is already written by "
                + "the query 'spring-kafka'", error("""
                        queries:
                          - id: spring-kafka
                            query: find java.import is 'org.springframework.kafka.*'
                            mapTo:
                              - {from: exists, to: detected_features.spring_kafka}
                          - id: kafka-listeners
                            query: find java.annotation is 'KafkaListener'
                            mapTo:
                              - {from: exists, to: detected_features.spring_kafka}
                        """));
    }

    @Test
    void unknownFieldOfMapToIsRejected() throws IOException {
        assertTrue(error("""
                queries:
                  - id: spring-kafka
                    query: find java.import is 'org.springframework.kafka.*'
                    mapTo:
                      - {from: exists, target: detected_features.spring_kafka}
                """).startsWith("Unrecognized field \"target\""));
    }

    @Test
    void builtInPlan() throws IOException {
        // F3 of #472: the plans of mcp/skills/analyze/plans are packaged in the JAR
        assertEquals(new Source.BuiltIn("spring-quarkus-planning.yml"),
                PlanLoader.locate("spring-quarkus-planning.yml", Optional.empty()));
        assertEquals(new Source.BuiltIn("java-app-v2.yml"), PlanLoader.locate(" java-app-v2.yml ", Optional.empty()));

        AnalyzePlan plan = PlanLoader.load(PlanLoader.locate("spring-quarkus-planning.yml", Optional.empty()));
        assertEquals("find application.framework is 'spring-boot'", plan.precondition());
        assertEquals(12, plan.queries().size());
        assertEquals(new MapTo("complexity", "metadata.complexity"), plan.queries().get(11).mapTo().get(0));
    }

    @Test
    void aFileOfThePlansDirOverridesTheBuiltInPlan(@TempDir Path plansDir) throws IOException {
        // As application.properties: the plan of the JAR is the default, quarkit.plans-dir overrides it
        Path file = Files.writeString(plansDir.resolve("spring-quarkus-planning.yml"), """
                queries:
                  - id: build-tool
                    query: find application.buildtool
                """);

        Source source = PlanLoader.locate("spring-quarkus-planning.yml", Optional.of(plansDir));
        assertEquals(new Source.PlansDir(file.toAbsolutePath().normalize()), source);
        assertEquals(1, PlanLoader.load(source).queries().size());
        // The other plans still come from the JAR
        assertEquals(new Source.BuiltIn("java-app-v2.yml"), PlanLoader.locate("java-app-v2.yml", Optional.of(plansDir)));
    }

    @Test
    void aPlanOfThePlansDirOnly(@TempDir Path plansDir) throws IOException {
        Path file = Files.writeString(plansDir.resolve("my-plan.yml"), "queries: []\n");

        assertEquals(new Source.PlansDir(file.toAbsolutePath().normalize()),
                PlanLoader.locate("my-plan.yml", Optional.of(plansDir)));
    }

    @Test
    void aPathIsAFile(@TempDir Path plansDir) throws IOException {
        // A path is read from the filesystem, also when its file name is the one of a built-in plan
        Files.writeString(plansDir.resolve("spring-quarkus-planning.yml"), "queries: []\n");

        assertEquals(new Source.File(Path.of("plans/spring-quarkus-planning.yml").toAbsolutePath()),
                PlanLoader.locate("plans/spring-quarkus-planning.yml", Optional.of(plansDir)));
    }

    @Test
    void withoutPlansDirAFileOfTheWorkingDirectoryOverridesTheBuiltInPlan() throws IOException {
        // As config/application.properties in Quarkus: the working directory is the default plans directory
        Path file = Path.of("spring-quarkus-planning.yml").toAbsolutePath();
        assertFalse(Files.exists(file), file + " must not exist before the test");
        try {
            Files.writeString(file, "queries: []\n");

            // A plain file: the guardrail checks it against quarkit.allowed-dirs
            assertEquals(new Source.File(file), PlanLoader.locate("spring-quarkus-planning.yml", Optional.empty()));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void withPlansDirAFileOfTheWorkingDirectoryIsNotRead(@TempDir Path plansDir) throws IOException {
        Path file = Path.of("plan-loader-test-working-dir.yml").toAbsolutePath();
        try {
            Files.writeString(file, "queries: []\n");

            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> PlanLoader.locate("plan-loader-test-working-dir.yml", Optional.of(plansDir)));
            assertEquals("Plan not found: 'plan-loader-test-working-dir.yml' is neither in "
                    + plansDir.toAbsolutePath().normalize() + " nor a plan packaged with the server", e.getMessage());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void aNameWhichIsNeitherInThePlansDirNorInTheJarIsRejected() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> PlanLoader.locate("unknown.yml", Optional.empty()));
        assertEquals("Plan not found: 'unknown.yml' is neither in " + Path.of("").toAbsolutePath()
                + " nor a plan packaged with the server", e.getMessage());
    }
}
