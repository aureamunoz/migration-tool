package dev.snowdrop.mtool.mcp;

import io.quarkiverse.mcp.server.*;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.junit.jupiter.api.Test;

import io.quarkiverse.mcp.server.Content.Type;
import io.quarkiverse.mcp.server.test.McpAssured;
import io.quarkiverse.mcp.server.test.McpAssured.McpStreamableTestClient;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@QuarkusTest
public class McpToolsTest {

    @Test
    public void verifyTools() {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsList(page -> {
                    assertEquals(4, page.size());
                    McpAssured.ToolInfo analyze = page.findByName("quarkit_analyze");
                    assertEquals("quarkit_analyze", analyze.name());

                    JsonObject sourceAnalyzeSchema = analyze.inputSchema();
                    JsonObject sourceAnalyzeProperties = sourceAnalyzeSchema.getJsonObject("properties");
                    assertNotNull(sourceAnalyzeProperties.getJsonObject("project_path"), sourceAnalyzeProperties.toString());
                    assertNotNull(sourceAnalyzeProperties.getJsonObject("query"), sourceAnalyzeProperties.toString());
                    assertNotNull(sourceAnalyzeProperties.getJsonObject("output_path"), sourceAnalyzeProperties.toString());
                    assertNotNull(sourceAnalyzeProperties.getJsonObject("report_type"), sourceAnalyzeProperties.toString());
                    assertNotNull(sourceAnalyzeProperties.getJsonObject("return_json"), sourceAnalyzeProperties.toString());

                    McpAssured.ToolInfo validate = page.findByName("quarkit_validate");
                    assertEquals("quarkit_validate", validate.name());
                    assertEquals("quarkit_references_list", page.findByName("quarkit_references_list").name());
                    assertEquals("quarkit_reference_lookup", page.findByName("quarkit_reference_lookup").name());
                })
                .thenAssertResults();
    }

    @Test
    public void testSourceAnalyzeResponse(@TempDir Path tempDir) throws IOException {
        Files.createDirectories(tempDir.resolve("src/main/java/demo"));
        Files.writeString(tempDir.resolve("src/main/java/demo/Hello.java"), "package demo; public class Hello {}");
        Path outputFile = tempDir.resolve("out/analyze.json");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all",
                        "output_path", outputFile.toString(), "return_json", true),
                        toolResponse -> {
                            assertFalse(toolResponse.isError());
                            // Only the JSON report, as text: no summary, no structured content
                            assertEquals(1, toolResponse.content().size());
                            assertNull(toolResponse.structuredContent());

                            JsonObject report = new JsonObject(toolResponse.firstContent().asText().text());
                            assertEquals("FOUND", report.getString("status"));
                            assertEquals("Found 1 match(es) in project '" + tempDir + "' across 1 query(ies)",
                                    report.getString("summary"));
                            assertEquals(outputFile.toString(), report.getString("outputPath"));
                            assertEquals(1, report.getInteger("totalMatches"), report.toString());
                            JsonObject query = report.getJsonArray("queries").getJsonObject(0);
                            assertEquals("java class all", query.getString("query"));
                            assertEquals(1, query.getInteger("count"));
                            JsonObject match = query.getJsonArray("matches").getJsonObject(0);
                            assertEquals("Path: src/main/java/demo/Hello.java, start: (1, 28), end: (1-33), text: Hello",
                                    match.getString("result"));
                        })
                .thenAssertResults();
        // With return_json, the server saves no file: the agent writes it
        assertFalse(Files.exists(outputFile), outputFile.toString());
    }

    @Test
    public void testSourceAnalyzeResponseSavedToOutputPath(@TempDir Path tempDir, @TempDir Path outputDir)
            throws IOException {
        Files.createDirectories(tempDir.resolve("src/main/java/demo"));
        Files.writeString(tempDir.resolve("src/main/java/demo/Hello.java"), "package demo; public class Hello {}");
        Path outputFile = outputDir.resolve("analyze/result.json");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all",
                        "output_path", outputFile.toString(), "return_json", true),
                        toolResponse -> {
                            assertFalse(toolResponse.isError());
                            // Act as the agent: read the outputPath field of the JSON report and save the JSON text
                            String json = toolResponse.firstContent().asText().text();
                            Path target = Path.of(new JsonObject(json).getString("outputPath"));
                            assertEquals(outputFile, target);
                            try {
                                Files.createDirectories(target.getParent());
                                Files.writeString(target, json);
                            } catch (IOException e) {
                                fail(e);
                            }
                        })
                .thenAssertResults();

        // Check the JSON fields directly from the saved file
        assertTrue(Files.exists(outputFile), outputFile.toString());
        JsonObject report = new JsonObject(Files.readString(outputFile));
        assertEquals("FOUND", report.getString("status"));
        assertEquals("Found 1 match(es) in project '" + tempDir + "' across 1 query(ies)", report.getString("summary"));
        assertEquals(tempDir.toString(), report.getString("projectPath"));
        assertEquals(outputFile.toString(), report.getString("outputPath"));
        assertEquals(1, report.getInteger("totalMatches"), report.toString());
        assertEquals(0, report.getInteger("invalidQueries"));
        assertEquals(1, report.getJsonObject("matchesPerFileType").getInteger("java"));

        JsonArray queries = report.getJsonArray("queries");
        assertEquals(1, queries.size());
        JsonObject query = queries.getJsonObject(0);
        assertEquals("java class all", query.getString("query"));
        assertEquals(1, query.getInteger("count"));
        assertNull(query.getString("error"));

        JsonArray matches = query.getJsonArray("matches");
        assertEquals(1, matches.size());
        JsonObject match = matches.getJsonObject(0);
        assertEquals("java-class", match.getString("id"));
        assertEquals("treesitter", match.getString("scannerType"));
        assertEquals("Path: src/main/java/demo/Hello.java, start: (1, 28), end: (1-33), text: Hello",
                match.getString("result"));
    }

    @Test
    public void testAnalyzeToFile(@TempDir Path tempDir, @TempDir Path outputDir) throws IOException {
        Files.createDirectories(tempDir.resolve("src/main/java/demo"));
        Files.writeString(tempDir.resolve("src/main/java/demo/Hello.java"), "package demo; public class Hello {}");
        // A folder which does not exist yet: the server must create it
        Path outputFile = outputDir.resolve("reports/analyze.json");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all",
                        "output_path", outputFile.toString()),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            String text = toolResponse.firstContent().asText().text();
                            // Only the fields of the analysis, as text: the matches are in the file
                            assertEquals(1, toolResponse.content().size());
                            assertEquals("""
                                    status: FOUND
                                    summary: Found 1 match(es) in project '%s' across 1 query(ies)
                                    projectPath: %s
                                    outputPath: %s
                                    totalMatches: 1
                                    invalidQueries: 0
                                    matchesPerFileType: java=1""".formatted(tempDir, tempDir, outputFile), text);
                            assertNull(toolResponse.structuredContent());
                        })
                .thenAssertResults();

        // The file written by the server contains the whole report, including the matches
        assertTrue(Files.exists(outputFile), outputFile.toString());
        JsonObject report = new JsonObject(Files.readString(outputFile));
        assertEquals("FOUND", report.getString("status"));
        assertEquals("Found 1 match(es) in project '" + tempDir + "' across 1 query(ies)", report.getString("summary"));
        assertEquals(tempDir.toString(), report.getString("projectPath"));
        assertEquals(outputFile.toString(), report.getString("outputPath"));
        assertEquals(1, report.getInteger("totalMatches"));
        assertEquals(1, report.getJsonObject("matchesPerFileType").getInteger("java"));
        JsonObject match = report.getJsonArray("queries").getJsonObject(0).getJsonArray("matches").getJsonObject(0);
        assertEquals("java-class", match.getString("id"));
        assertEquals("Path: src/main/java/demo/Hello.java, start: (1, 28), end: (1-33), text: Hello",
                match.getString("result"));
    }

    @Test
    public void testAnalyzeToFileNoMatches(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("README.md"), "# Empty project");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                // No output_path: the report is saved to <project_path>/quarkit-analyze.json
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all"),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            String text = toolResponse.firstContent().asText().text();
                            assertEquals(
                                    """
                                            status: NO_MATCHES
                                            summary: No matches found in project '%s' for 1 query(ies)
                                            projectPath: %s
                                            outputPath: %s
                                            totalMatches: 0
                                            invalidQueries: 0
                                            matchesPerFileType: java=0""".formatted(tempDir, tempDir,
                                            tempDir.resolve("quarkit-analyze.json")),
                                    text);
                            assertNull(toolResponse.structuredContent());
                        })
                .thenAssertResults();

        // The report is written even when there are no matches
        Path outputFile = tempDir.resolve("quarkit-analyze.json");
        assertTrue(Files.exists(outputFile), outputFile.toString());
        JsonObject report = new JsonObject(Files.readString(outputFile));
        assertEquals("NO_MATCHES", report.getString("status"));
        assertEquals("No matches found in project '" + tempDir + "' for 1 query(ies)", report.getString("summary"));
        assertEquals(0, report.getInteger("totalMatches"));
        assertTrue(report.getJsonArray("queries").getJsonObject(0).getJsonArray("matches").isEmpty());
    }

    @Test
    public void testSourceAnalyzeNoMatches(@TempDir Path tempDir) throws IOException {
        // A project without any java source: the query must not produce any match
        Files.createDirectories(tempDir.resolve("src/main/resources"));
        Files.writeString(tempDir.resolve("README.md"), "# Empty project");
        Path outputFile = tempDir.resolve("analyze.json");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all",
                        "output_path", outputFile.toString(), "return_json", true),
                        toolResponse -> {
                            assertFalse(toolResponse.isError());
                            assertEquals(1, toolResponse.content().size());
                            assertNull(toolResponse.structuredContent());

                            JsonObject report = new JsonObject(toolResponse.firstContent().asText().text());
                            assertEquals("NO_MATCHES", report.getString("status"));
                            assertEquals("No matches found in project '" + tempDir + "' for 1 query(ies)",
                                    report.getString("summary"));
                            assertEquals(0, report.getInteger("totalMatches"), report.toString());
                            assertEquals(0, report.getJsonObject("matchesPerFileType").getInteger("java"));
                            JsonObject query = report.getJsonArray("queries").getJsonObject(0);
                            assertEquals("java class all", query.getString("query"));
                            assertEquals(0, query.getInteger("count"));
                            assertTrue(query.getJsonArray("matches").isEmpty(), query.toString());
                        })
                .thenAssertResults();
    }

    /**
     * The response with and without return_json: one text content, the summary (fields of the analysis, without JSON) with
     * return_json=false, only the JSON report with return_json=true. Never any structured content.
     */
    @Test
    public void testResponseWithAndWithoutReturnJson(@TempDir Path tempDir) throws IOException {
        createSampleProject(tempDir);
        Path outputFile = tempDir.resolve("quarkit-analyze.json");
        String summary = """
                status: FOUND
                summary: Found 6 match(es) in project '%s' across 5 query(ies), 1 invalid query(ies)
                projectPath: %s
                outputPath: %s
                totalMatches: 6
                invalidQueries: 1
                matchesPerFileType: java=5, properties=1""".formatted(tempDir, tempDir, outputFile);
        String[] jsonOfTheServer = new String[1];

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                // return_json=false (default): only the summary, the server saves the JSON report
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                        "return_json", false),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            assertEquals(1, toolResponse.content().size(), toolResponse.toString());
                            String text = toolResponse.firstContent().asText().text();
                            assertEquals(summary, text);
                            assertFalse(text.contains("{"), "no JSON in the response: " + text);
                            assertNull(toolResponse.structuredContent());
                        })
                .thenAssertResults();
        assertTrue(Files.exists(outputFile), outputFile.toString());
        jsonOfTheServer[0] = Files.readString(outputFile);
        Files.delete(outputFile);

        client.when()
                // return_json=true: only the JSON report string, no summary; the server saves no file
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                        "return_json", true),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            assertEquals(1, toolResponse.content().size(), toolResponse.toString());
                            assertNull(toolResponse.structuredContent());

                            // The JSON report string is the same report as the file saved without return_json
                            String json = toolResponse.firstContent().asText().text();
                            assertTrue(json.startsWith("{") && json.endsWith("}"), "only JSON: " + json);
                            assertEquals(new JsonObject(jsonOfTheServer[0]), new JsonObject(json));
                            JsonObject report = new JsonObject(json);
                            assertEquals("FOUND", report.getString("status"));
                            assertEquals(outputFile.toString(), report.getString("outputPath"));
                            assertEquals(5, report.getJsonArray("queries").size());
                            assertEquals(1, report.getJsonArray("queries").getJsonObject(0).getJsonArray("matches").size());
                        })
                .thenAssertResults();
        assertFalse(Files.exists(outputFile), "no file saved with return_json=true: " + outputFile);
    }

    @Test
    public void testReturnJsonOnlyWithJsonReportType(@TempDir Path tempDir) throws IOException {
        createSampleProject(tempDir);

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                // With return_json, the server saves no file: a Markdown or YAML report cannot be requested
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                        "report_type", "md", "return_json", true),
                        toolResponse -> {
                            assertTrue(toolResponse.isError(), toolResponse.toString());
                            assertEquals("Invalid report_type 'md' with return_json=true: the server saves no file, "
                                    + "use report_type 'json'", toolResponse.firstContent().asText().text());
                        })
                .thenAssertResults();
        assertFalse(Files.exists(tempDir.resolve("quarkit-analyze.json")));
        assertFalse(Files.exists(tempDir.resolve("quarkit-analyze.md")));
    }

    @Test
    public void testReferencesList() {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_references_list", Map.of(), toolResponse -> {
                    JsonArray maps = new JsonArray(toolResponse.content().get(0).asText().text());
                    assertEquals(3, maps.size());
                    assertEquals("annotation", maps.getJsonObject(0).getString("map"));
                    assertEquals("config", maps.getJsonObject(1).getString("map"));
                    assertEquals("dependency", maps.getJsonObject(2).getString("map"));
                    assertTrue(maps.getJsonObject(0).getJsonArray("sections").contains("Dependency Injection"));
                    assertTrue(maps.getJsonObject(0).getInteger("records") > 0);
                })
                .thenAssertResults();
    }

    @Test
    public void testReferenceLookupHit() {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_reference_lookup", Map.of("map", "annotation", "key", "@Primary"), toolResponse -> {
                    JsonArray rows = new JsonArray(toolResponse.content().get(0).asText().text());
                    assertEquals(1, rows.size());
                    JsonObject row = rows.getJsonObject(0);
                    assertEquals("@Primary", row.getString("spring"));
                    assertEquals("NOT_SUPPORTED", row.getString("compat"));
                    assertNotNull(row.getString("notes"));
                })
                .thenAssertResults();
    }

    @Test
    public void testReferenceLookupCompatMode() {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_reference_lookup",
                        Map.of("map", "dependency", "key", "spring-boot-starter-web", "mode", "compat"),
                        toolResponse -> {
                            JsonArray rows = new JsonArray(toolResponse.content().get(0).asText().text());
                            assertFalse(rows.isEmpty());
                            JsonObject row = rows.getJsonObject(0);
                            assertEquals("SUPPORTED", row.getString("compat"));
                            assertNull(row.getString("notes"));
                            assertNull(row.getString("section"));
                        })
                .thenAssertResults();
    }

    @Test
    public void testReferenceLookupMiss() {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_reference_lookup", Map.of("map", "annotation", "key", "@DoesNotExist"),
                        toolResponse -> {
                            assertEquals(0, new JsonArray(toolResponse.content().get(0).asText().text()).size());
                        })
                .thenAssertResults();
    }

    @Test
    public void testReferenceLookupBySection() {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_reference_lookup",
                        Map.of("map", "annotation", "section", "Dependency Injection"),
                        toolResponse -> {
                            JsonArray rows = new JsonArray(toolResponse.content().get(0).asText().text());
                            assertTrue(rows.size() > 1);
                            for (int i = 0; i < rows.size(); i++) {
                                assertEquals("Dependency Injection", rows.getJsonObject(i).getString("section"));
                            }
                        })
                .thenAssertResults();
    }

    @Test
    public void testReferenceLookupBySectionAndKey() {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_reference_lookup",
                        Map.of("map", "annotation", "section", "Dependency Injection", "key", "@Primary"),
                        toolResponse -> {
                            JsonArray rows = new JsonArray(toolResponse.content().get(0).asText().text());
                            assertEquals(1, rows.size());
                            assertEquals("@Primary", rows.getJsonObject(0).getString("spring"));
                        })
                .thenAssertResults();
    }

    @Test
    public void testReferenceLookupWithoutSectionNorKey() {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_reference_lookup", Map.of("map", "annotation"), toolResponse -> {
                    assertTrue(new JsonObject(toolResponse.content().get(0).asText().text()).containsKey("error"));
                })
                .thenAssertResults();
    }

    @Test
    public void testReferenceLookupUnknownMap() {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_reference_lookup", Map.of("map", "unknown", "key", "x"), toolResponse -> {
                    assertTrue(new JsonObject(toolResponse.content().get(0).asText().text()).containsKey("error"));
                })
                .thenAssertResults();
    }

    @Test
    public void testReferenceResources() {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .resourcesList(page -> assertNotNull(page.findByUri("mtool://references/annotation-map")))
                .resourcesRead("mtool://references/annotation-map", response -> {
                    assertTrue(new JsonArray(response.contents().get(0).asText().text()).size() > 0);
                })
                .resourcesTemplatesList(page -> assertNotNull(page.findByUriTemplate("mtool://references/{map}/{key}")))
                .thenAssertResults();
    }

    private static Path createSampleProject(Path dir) throws IOException {
        Files.createDirectories(dir.resolve("src/main/java/demo"));
        Files.createDirectories(dir.resolve("src/main/resources"));
        Files.writeString(dir.resolve("src/main/java/demo/Hello.java"),
                "package demo;\n@Deprecated\npublic class Hello {\n  @Deprecated\n  void a() {}\n  @Override\n  public String toString() { return \"\"; }\n}\n");
        Files.writeString(dir.resolve("src/main/java/demo/Greeter.java"), "package demo;\npublic interface Greeter {}\n");
        Files.writeString(dir.resolve("src/main/resources/application.properties"), "server.port=8081\n");
        return dir;
    }

    private static final String SAMPLE_QUERIES = "java class all;java annotation all;java interface all;properties all;bad";

    @Test
    public void testAnalyzeToFileWithMarkdownReport(@TempDir Path tempDir, @TempDir Path outputDir) throws IOException {
        createSampleProject(tempDir);
        Path outputFile = outputDir.resolve("reports/analyze.json");
        Path reportFile = outputDir.resolve("reports/analyze.md");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                        "output_path", outputFile.toString(), "report_type", "markdown"),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            String text = toolResponse.firstContent().asText().text();
                            // outputPath lists all the files saved by the server
                            assertTrue(text.contains("\noutputPath: " + outputFile + ", " + reportFile + "\n"), text);
                            assertTrue(text.endsWith("\ninvalidQueries: 1\nmatchesPerFileType: java=5, properties=1"), text);
                            assertNull(toolResponse.structuredContent());
                        })
                .thenAssertResults();

        String expected = """
                ## Summary
                Found 6 match(es) in project '%s' across 5 query(ies), 1 invalid query(ies)

                ## Matches per query
                - java class all: 1
                - java annotation all: 3
                - java interface all: 1
                - properties all: 1
                - bad: 0

                ## Matches per file type
                - java: 5
                - properties: 1

                ## Queries without matches or with an error
                - bad: query must have at least 2 parts: <fileType> [<symbol>] <operation>

                ## Java files parsed
                - src/main/java/demo/Greeter.java
                - src/main/java/demo/Hello.java

                ## Java classes and interfaces
                - Hello (class)
                - Greeter (interface)

                ## Annotations
                - @Deprecated: 2
                - @Override: 1

                ## Maven dependencies
                none

                ## Properties
                - server.port=8081

                ## JSON file
                %s
                """.formatted(tempDir, outputFile);
        assertEquals(expected, Files.readString(reportFile));
    }

    @Test
    public void testAnalyzeToFileWithMarkdownReportNoMatches(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("README.md"), "# Empty project");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all",
                        "report_type", "markdown"),
                        toolResponse -> assertFalse(toolResponse.isError(), toolResponse.toString()))
                .thenAssertResults();

        String expected = """
                ## Summary
                No matches found in project '%s' for 1 query(ies)

                ## Matches per query
                - java class all: 0

                ## Matches per file type
                - java: 0

                ## Queries without matches or with an error
                - java class all: no matches

                ## Java files parsed
                none

                ## Java classes and interfaces
                none

                ## Annotations
                none

                ## Maven dependencies
                none

                ## Properties
                none

                ## JSON file
                %s
                """.formatted(tempDir, tempDir.resolve("quarkit-analyze.json"));
        assertEquals(expected, Files.readString(tempDir.resolve("quarkit-analyze.md")));
    }

    @Test
    public void testAnalyzeToFileInvalidReportMode(@TempDir Path tempDir) {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all",
                        "report_type", "html"),
                        toolResponse -> {
                            assertTrue(toolResponse.isError(), toolResponse.toString());
                            assertTrue(toolResponse.firstContent().asText().text().contains("Invalid report_type 'html'"));
                        })
                .thenAssertResults();
    }

    /**
     * report_type md or yml: the JSON report is saved, then writing the Markdown or YAML report fails. The error tells
     * that the JSON report has been saved, otherwise the user thinks that nothing was saved.
     */
    @Test
    public void testReportFailureTellsThatTheJsonReportIsSaved(@TempDir Path tempDir) throws IOException {
        createSampleProject(tempDir);
        Path jsonFile = tempDir.resolve("quarkit-analyze.json");
        for (String[] type : new String[][] { { "md", "Markdown", "quarkit-analyze.md" },
                { "yml", "YAML", "quarkit-analyze.yml" } }) {
            // A folder with the name of the report file: writing the report fails
            Path reportFile = Files.createDirectories(tempDir.resolve(type[2]));
            Files.deleteIfExists(jsonFile);

            McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
            client.when()
                    .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                            "report_type", type[0]),
                            toolResponse -> {
                                assertTrue(toolResponse.isError(), toolResponse.toString());
                                String text = toolResponse.firstContent().asText().text();
                                assertTrue(text.startsWith("Failed to write the " + type[1] + " report to '" + reportFile
                                        + "': "), text);
                                assertTrue(text.endsWith(". The JSON analyze report has been saved to the file: "
                                        + jsonFile), text);
                            })
                    .thenAssertResults();
            assertTrue(Files.isRegularFile(jsonFile), "the JSON report is saved: " + jsonFile);
            Files.delete(reportFile);
        }
    }

    @Test
    public void testAnalyzeToFileWithYamlReport(@TempDir Path tempDir) throws IOException {
        createSampleProject(tempDir);
        Path outputFile = tempDir.resolve("quarkit-analyze.json");
        Path yamlFile = tempDir.resolve("quarkit-analyze.yml");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                        "report_type", "yaml"),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            String text = toolResponse.firstContent().asText().text();
                            assertTrue(text.contains("\noutputPath: " + outputFile + ", " + yamlFile + "\n"), text);
                            assertNull(toolResponse.structuredContent());
                        })
                .thenAssertResults();

        // The YAML report has the same content as the JSON report, and no Markdown report is written
        JsonNode json = new ObjectMapper().readTree(outputFile.toFile());
        JsonNode yaml = new YAMLMapper().readTree(yamlFile.toFile());
        assertEquals(json, yaml);
        assertFalse(Files.exists(tempDir.resolve("quarkit-analyze.md")));
    }

    @Test
    public void testAnalyzeToFileReportTypeAliases(@TempDir Path tempDir) throws IOException {
        createSampleProject(tempDir);
        Path mdFile = tempDir.resolve("quarkit-analyze.md");
        Path ymlFile = tempDir.resolve("quarkit-analyze.yml");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                // md = markdown, yml = yaml, case-insensitive
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                        "report_type", "md"),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            assertTrue(toolResponse.firstContent().asText().text().contains(", " + mdFile + "\n"));
                        })
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                        "report_type", "YML"),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            assertTrue(toolResponse.firstContent().asText().text().contains(", " + ymlFile + "\n"));
                        })
                // The error lists all the accepted types
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                        "report_type", "pdf"),
                        toolResponse -> {
                            assertTrue(toolResponse.isError(), toolResponse.toString());
                            assertEquals("Invalid report_type 'pdf': use one of [json, markdown, md, yaml, yml]",
                                    toolResponse.firstContent().asText().text());
                        })
                .thenAssertResults();
        assertTrue(Files.readString(mdFile).startsWith("## Summary\n"));
        assertTrue(Files.readString(ymlFile).startsWith("---\nstatus: \"FOUND\""), Files.readString(ymlFile));
    }

    @Test
    public void testAnalyzeToFileOneReportTypePerCall(@TempDir Path tempDir) throws IOException {
        createSampleProject(tempDir);

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                // A list of types is rejected: one type per call
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                        "report_type", "md,yml"),
                        toolResponse -> {
                            assertTrue(toolResponse.isError(), toolResponse.toString());
                            assertTrue(toolResponse.firstContent().asText().text().startsWith("Invalid report_type 'md,yml'"));
                        })
                .thenAssertResults();
        assertFalse(Files.exists(tempDir.resolve("quarkit-analyze.md")));
        assertFalse(Files.exists(tempDir.resolve("quarkit-analyze.yml")));
    }
}
