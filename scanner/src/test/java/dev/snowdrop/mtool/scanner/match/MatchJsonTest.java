package dev.snowdrop.mtool.scanner.match;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.match.AnnotationMatch;
import dev.snowdrop.mtool.model.analyze.match.DependencyMatch;
import dev.snowdrop.mtool.model.analyze.match.JavaTypeMatch;
import dev.snowdrop.mtool.model.analyze.match.Match;
import dev.snowdrop.mtool.model.analyze.match.RecipeMatch;
import dev.snowdrop.mtool.model.java.JavaTypeKind;
import dev.snowdrop.mtool.model.analyze.match.BuildToolMatch;
import dev.snowdrop.mtool.model.analyze.match.FileContentMatch;
import dev.snowdrop.mtool.model.analyze.match.FrameworkMatch;
import dev.snowdrop.mtool.model.analyze.match.JavaVersionMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.analyze.match.Position;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The JSON of the matches, as written in the MCP report: a field which does not apply to the query is left out, a
 * value which is not found is "unknown".
 */
class MatchJsonTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(Match match) throws Exception {
        return mapper.readTree(mapper.writeValueAsString(new Result("id", "maven", match))).get("result");
    }

    @Test
    void frameworkVersionNotAsked() throws Exception {
        // find application.framework: no version field
        JsonNode json = json(new FrameworkMatch("spring-boot", null, Location.of("pom.xml", 4, 11), "parent ..."));
        assertFalse(json.has("version"), json.toString());
        assertEquals("spring-boot", json.get("name").asText());
    }

    @Test
    void frameworkVersionNotFound() throws Exception {
        // find application.framework.version, version not found
        JsonNode json = json(new FrameworkMatch("quarkus", "unknown", Location.of("pom.xml", 13, 19), "BOM ..."));
        assertEquals("unknown", json.get("version").asText());
    }

    @Test
    void buildToolVersionNotFound() throws Exception {
        // No wrapper: the detector gives a null version, the match "unknown"
        JsonNode json = json(new BuildToolMatch(BuildToolMatch.Type.Maven, null));
        assertEquals("{\"type\":\"build-tool\",\"name\":\"Maven\",\"version\":\"unknown\"}", json.toString());
    }

    @Test
    void javaVersionNotFound() throws Exception {
        JsonNode json = json(new JavaVersionMatch(null, Location.of("pom.xml"), "not set (Maven default)"));
        assertEquals("unknown", json.get("version").asText());
    }

    @Test
    void fileContent() throws Exception {
        // The text and the line are in the location
        JsonNode json = json(new FileContentMatch(new Location("application.properties", new Position(2, 1),
                new Position(2, 22), "spring.datasource.url", "spring.datasource.url=jdbc:h2:mem:")));
        assertEquals(
                "{\"type\":\"file-content\",\"location\":{\"file\":\"application.properties\",\"start\":{\"line\":2,\"column\":1},"
                        + "\"end\":{\"line\":2,\"column\":22},\"text\":\"spring.datasource.url\","
                        + "\"lineContent\":\"spring.datasource.url=jdbc:h2:mem:\"}}",
                json.toString());
    }

    @Test
    void locationWithoutPosition() throws Exception {
        // Only the file: no start/end fields; the line without column: no column field
        assertEquals("{\"file\":\"build.gradle\"}",
                json(new FrameworkMatch("spring", null, Location.of("build.gradle"), "d")).get("location").toString());
        assertEquals("{\"file\":\"build.gradle\",\"start\":{\"line\":3}}",
                json(new FrameworkMatch("spring", null, Location.of("build.gradle", 3), "d")).get("location").toString());
    }

    /**
     * One match of each kind, with its optional fields set and left empty: {@code analyze} writes them in the report,
     * {@code transform} reads the report back.
     */
    private static final List<Match> ALL_KINDS = List.of(
            new AnnotationMatch("Table", "jakarta.persistence.Table", Map.of("name", "\"tasks\""),
                    new Location("src/main/java/demo/Task.java",
                            new Position(7, 1), new Position(7, 23), "@Table(name = \"tasks\")", "@Table(name = \"tasks\")")),
            new AnnotationMatch("Entity", null, Map.of(), Location.of("src/main/java/demo/Task.java", 6, 1)),
            new BuildToolMatch(BuildToolMatch.Type.Maven, "3.9.4"),
            new BuildToolMatch(BuildToolMatch.Type.Gradle, null),
            new DependencyMatch("org.springframework", "spring-web", "6.1.0", Location.of("pom.xml", 20, 9)),
            new DependencyMatch("org.springframework", "spring-web", null, Location.of("pom.xml", 20, 9)),
            new FileContentMatch(new Location("application.properties", new Position(2, 1), new Position(2, 22),
                    "spring.datasource.url", "spring.datasource.url=jdbc:h2:mem:")),
            new FrameworkMatch("spring-boot", "3.5.3", Location.of("pom.xml", 4, 11), "parent"),
            new FrameworkMatch("spring-boot", null, Location.of("pom.xml"), null),
            new JavaTypeMatch("demo.TaskController", JavaTypeKind.CLASS, "demo.Base", List.of("demo.Api"),
                    Location.of("src/main/java/demo/TaskController.java", 5, 1)),
            new JavaTypeMatch("demo.Api", null, null, List.of(), Location.of("src/main/java/demo/Api.java")),
            new JavaVersionMatch("21", Location.of("pom.xml", 12, 23), "maven.compiler.release"),
            new JavaVersionMatch(null, null, null),
            new RecipeMatch("org.openrewrite.FindSourceFiles", null,
                    new Location("pom.xml", null, null, "<project>", null)));

    @Test
    void readBackEveryKind() throws Exception {
        // The same settings as the report written by analyze (ResultsService.exportAsJson)
        ObjectMapper writer = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_EMPTY);
        List<Result> results = ALL_KINDS.stream().map(match -> new Result("id", "scanner", match)).toList();

        String json = writer.writeValueAsString(results);
        List<Result> read = new ObjectMapper().readValue(json, new TypeReference<List<Result>>() {
        });

        assertEquals(results, read);
    }

    @Test
    void typeProperty() throws Exception {
        assertEquals("annotation", json(ALL_KINDS.get(0)).get("type").asText());
        assertEquals("build-tool", json(ALL_KINDS.get(2)).get("type").asText());
    }

    @Test
    void everyKindIsRegistered() {
        // A new match added to "permits" but not to @JsonSubTypes could be written but not read back
        Set<Class<?>> registered = Arrays.stream(Match.class.getAnnotation(JsonSubTypes.class).value())
                .map(JsonSubTypes.Type::value).collect(Collectors.toSet());
        assertEquals(Set.of(Match.class.getPermittedSubclasses()), registered);
        assertEquals(registered, ALL_KINDS.stream().map(Object::getClass).collect(Collectors.toSet()));
    }
}
