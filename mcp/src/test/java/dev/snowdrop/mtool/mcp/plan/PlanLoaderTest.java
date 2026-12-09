package dev.snowdrop.mtool.mcp.plan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.PlanQuery;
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
}
