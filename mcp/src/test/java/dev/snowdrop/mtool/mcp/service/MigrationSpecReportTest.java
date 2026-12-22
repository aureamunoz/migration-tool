package dev.snowdrop.mtool.mcp.service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * F3 of #472: the outputs of the analyze report written to migration-spec.yaml.
 */
class MigrationSpecReportTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final YAMLMapper YAML = new YAMLMapper();

    private final MigrationSpecReport generator = new MigrationSpecReport();

    /**
     * The JSON analyze report with the outputs computed by spring-quarkus-planning.yml on spring-boot-todo-app.
     */
    private static JsonNode report() throws IOException {
        return JSON.readTree("""
                {
                  "status": "FOUND",
                  "outputs": {
                    "source_technology.build_tool": "Maven",
                    "source_technology.spring_boot_version": "3.5.3",
                    "source_technology.java_version": "21",
                    "detected_features.spring_web": true,
                    "detected_features.spring_kafka": false,
                    "metadata.complexity": "low"
                  },
                  "queries": []
                }
                """);
    }

    private static JsonNode yaml(String content) throws IOException {
        return YAML.readTree(content);
    }

    @Test
    void theFileIsNextToTheJsonReport() {
        assertEquals(Path.of("/target/migration-spec.yaml"), generator.path(Path.of("/target/quarkit-analyze.json")));
    }

    @Test
    void reportType() {
        assertEquals(List.of("migration-spec"), generator.types());
    }

    @Test
    void createsTheFileWhenItDoesNotExist() throws IOException {
        JsonNode spec = yaml(generator.generate(report(), null));

        assertEquals("Maven", spec.at("/source_technology/build_tool").asText());
        assertEquals("3.5.3", spec.at("/source_technology/spring_boot_version").asText());
        assertTrue(spec.at("/detected_features/spring_web").asBoolean());
        assertFalse(spec.at("/detected_features/spring_kafka").asBoolean());
        assertEquals("low", spec.at("/metadata/complexity").asText());
        // Only the fields computed by quarkit
        assertEquals(List.of("source_technology", "detected_features", "metadata"), fieldNames(spec));
    }

    @Test
    void theVersionsStayStrings() throws IOException {
        // As in the schema of planning.md: java_version: "21", not the number 21
        JsonNode spec = yaml(generator.generate(report(), null));

        assertTrue(spec.at("/source_technology/java_version").isTextual());
        assertTrue(spec.at("/source_technology/spring_boot_version").isTextual());
    }

    @Test
    void keepsTheStyleOfTheFieldsOfTheSkill() throws IOException {
        // A file written by the skill: a multi-line text, a flow list and a value without quotes
        String existing = """
                source_technology:
                  java_version: "17"
                decisions:
                  strategy: spring-compat
                  rationale: |
                    Small app.
                    Keep Spring annotations.
                """;

        String content = generator.generate(report(), existing);

        assertTrue(content.contains("""
                  rationale: |
                    Small app.
                    Keep Spring annotations.
                """), content);
        assertTrue(content.contains("  strategy: spring-compat\n"), content);
        assertTrue(content.contains("  java_version: \"21\"\n"), content);
        assertTrue(content.contains("  build_tool: Maven\n"), content);
    }

    @Test
    void keepsTheFieldsOfTheSkill() throws IOException {
        String existing = """
                project:
                  name: "spring-boot-todo-app-quarkus"
                source_technology:
                  spring_boot_version: "3.4.0"
                  java_version: "17"
                  build_tool: "Gradle"
                target_technology:
                  quarkus_version: "3.40.1"
                detected_features:
                  spring_web: false
                  view_layer: true
                decisions:
                  strategy: "full-quarkus"
                metadata:
                  complexity: "high"
                  generatedAt: "2026-11-20T13:05:15Z"
                """;

        JsonNode spec = yaml(generator.generate(report(), existing));

        // The fields computed by quarkit are replaced
        assertEquals("3.5.3", spec.at("/source_technology/spring_boot_version").asText());
        assertEquals("21", spec.at("/source_technology/java_version").asText());
        assertEquals("Maven", spec.at("/source_technology/build_tool").asText());
        assertTrue(spec.at("/detected_features/spring_web").asBoolean());
        assertEquals("low", spec.at("/metadata/complexity").asText());
        // The other fields are kept, in their order
        assertEquals("spring-boot-todo-app-quarkus", spec.at("/project/name").asText());
        assertEquals("3.40.1", spec.at("/target_technology/quarkus_version").asText());
        assertEquals("full-quarkus", spec.at("/decisions/strategy").asText());
        assertEquals("2026-11-20T13:05:15Z", spec.at("/metadata/generatedAt").asText());
        assertEquals(List.of("project", "source_technology", "target_technology", "detected_features", "decisions",
                "metadata"), fieldNames(spec));
    }

    @Test
    void aFieldWithoutValueIsNotWritten() throws IOException {
        // view_layer is not computed by quarkit (F5): the value of the skill is kept
        String existing = """
                detected_features:
                  view_layer: true
                """;

        JsonNode spec = yaml(generator.generate(report(), existing));

        assertTrue(spec.at("/detected_features/view_layer").asBoolean());
        assertTrue(spec.at("/detected_features/spring_web").asBoolean());
    }

    @Test
    void aSectionWhichIsNotAnObjectIsReplaced() throws IOException {
        JsonNode spec = yaml(generator.generate(report(), "metadata:\n"));

        assertEquals("low", spec.at("/metadata/complexity").asText());
    }

    @Test
    void anEmptyFileIsLikeNoFile() throws IOException {
        JsonNode spec = yaml(generator.generate(report(), ""));

        assertEquals("Maven", spec.at("/source_technology/build_tool").asText());
    }

    /**
     * No spec, and the message gives the reason: the agent can tell the user without reading the JSON report.
     */
    private String noSpec(String report) {
        JsonNode node;
        try {
            node = JSON.readTree(report);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        String reason = generator.whyNoContent(node).orElseThrow();
        // generate() must not be called without value
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> generator.generate(node, null));
        assertEquals(reason, e.getMessage());
        return reason;
    }

    @Test
    void contentWhenAFieldHasAValue() throws IOException {
        assertTrue(generator.whyNoContent(report()).isEmpty());
    }

    @Test
    void noSpecWhenThePreconditionIsNotMet() {
        assertEquals("the application does not meet the precondition of the plan: "
                + "find application.framework is 'spring-boot'", noSpec("""
                        {
                          "status": "PRECONDITION_NOT_MET",
                          "precondition": {"query": "find application.framework is 'spring-boot'", "matched": false},
                          "queries": []
                        }
                        """));
    }

    @Test
    void noSpecWhenThePreconditionCannotBeEvaluated() {
        assertEquals("the precondition of the plan cannot be evaluated: no scanner supports the query 'find foo.bar'",
                noSpec("""
                        {
                          "status": "PRECONDITION_ERROR",
                          "precondition": {"query": "find foo.bar", "matched": false,
                                           "error": "no scanner supports the query 'find foo.bar'"},
                          "queries": []
                        }
                        """));
    }

    @Test
    void noSpecWhenNoQueryHasAMapTo() {
        assertEquals("no query has a mapTo: use a plan with mapTo, e.g. spring-quarkus-planning.yml", noSpec("""
                {"status": "FOUND", "queries": []}
                """));
    }

    @Test
    void noSpecWhenNoFieldHasAValue() {
        assertEquals("no field has a value: [java-version: the match java-version has no field result.versoin]", noSpec("""
                {
                  "status": "FOUND",
                  "outputs": {},
                  "warnings": ["java-version: the match java-version has no field result.versoin"],
                  "queries": []
                }
                """));
    }

    @Test
    void anExistingFileWhichIsNotAMapping() {
        IOException e = assertThrows(IOException.class, () -> generator.generate(report(), "- a\n- b\n"));
        assertTrue(e.getMessage().contains("migration-spec.yaml"), e.getMessage());
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
