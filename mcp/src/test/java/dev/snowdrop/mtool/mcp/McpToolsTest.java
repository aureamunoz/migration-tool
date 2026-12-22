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
import java.util.List;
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
                            assertHelloClass(match);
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
        assertHelloClass(match);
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
        assertHelloClass(match);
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
                - @java.lang.Deprecated: 2
                - @java.lang.Override: 1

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
                            assertEquals(
                                    "Invalid report_type 'pdf': use one of [json, markdown, md, migration-spec, yaml, yml]",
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

    // --- query: path of a plan file

    private static final String PLAN = """
            name: Plan to analyze the sample project
            scanner: treesitter
            queries:
              - id: java-classes
                description: Classes of the project
                query: find all java.class
              - id: java-annotations
                query: find all java.annotation
              - id: java-interfaces
                query: find all java.interface
              - id: properties
                query: find all properties
              - id: bad
                query: not a query !
            """;

    private static JsonObject analyzeToJson(Path project, Path planFile) {
        JsonObject[] report = new JsonObject[1];
        McpAssured.newConnectedStreamableClient().when()
                .toolsCall("quarkit_analyze", Map.of("project_path", project.toString(), "query", planFile.toString(),
                        "return_json", true),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            report[0] = new JsonObject(toolResponse.firstContent().asText().text());
                        })
                .thenAssertResults();
        return report[0];
    }

    @Test
    public void testAnalyzeWithPlanFile(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        createSampleProject(tempDir);
        Path planFile = Files.writeString(planDir.resolve("plan.yml"), PLAN);
        Path inlineReport = tempDir.resolve("inline.json");
        Path planReport = tempDir.resolve("plan.json");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", SAMPLE_QUERIES,
                        "output_path", inlineReport.toString()),
                        toolResponse -> assertFalse(toolResponse.isError(), toolResponse.toString()))
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", planFile.toString(),
                        "output_path", planReport.toString()),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            String text = toolResponse.firstContent().asText().text();
                            assertTrue(text.startsWith("status: FOUND\nplan: Plan to analyze the sample project\n"), text);
                            assertTrue(text.contains(" across 5 query(ies), 1 invalid query(ies)\n"), text);
                        })
                .thenAssertResults();

        // The plan finds the same matches as the inline queries
        JsonObject inline = new JsonObject(Files.readString(inlineReport));
        JsonObject plan = new JsonObject(Files.readString(planReport));
        assertTrue(plan.getInteger("totalMatches") > 0, plan.toString());
        assertEquals(inline.getInteger("totalMatches"), plan.getInteger("totalMatches"));
        assertEquals(inline.getJsonObject("matchesPerFileType"), plan.getJsonObject("matchesPerFileType"));
        assertEquals("Plan to analyze the sample project", plan.getString("plan"));
        assertFalse(plan.containsKey("precondition"), plan.toString());

        // Each query of the report has the id of the plan query, its description and the scanner which ran it
        JsonArray queries = plan.getJsonArray("queries");
        JsonObject classes = queries.getJsonObject(0);
        assertEquals("java-classes", classes.getString("id"));
        assertEquals("find all java.class", classes.getString("query"));
        assertEquals("Classes of the project", classes.getString("description"));
        assertEquals("treesitter", classes.getString("scanner"));
        assertEquals(inline.getJsonArray("queries").getJsonObject(0).getJsonArray("matches"),
                classes.getJsonArray("matches"));
        assertFalse(queries.getJsonObject(1).containsKey("description"), queries.getJsonObject(1).toString());

        // The query which cannot be parsed is reported as invalid
        JsonObject bad = queries.getJsonObject(4);
        assertEquals("bad", bad.getString("id"));
        assertEquals(1, plan.getInteger("invalidQueries"));
        assertEquals("query cannot be parsed with the query language, e.g. 'find all java.class'", bad.getString("error"));
        assertNull(bad.getString("scanner"));

        // An inline query has the query itself as id, and no plan
        assertEquals("java class all", inline.getJsonArray("queries").getJsonObject(0).getString("id"));
        assertFalse(inline.containsKey("plan"), inline.toString());
    }

    @Test
    public void testAnalyzeWithPlanFileOrQuery(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        createSampleProject(tempDir);
        // The clauses combined with OR are all run: their matches are aggregated in the report of the query
        Path planFile = Files.writeString(planDir.resolve("plan.yaml"), """
                name: or
                queries:
                  - id: java-types
                    query: find all java.class OR find all java.interface
                """);
        JsonObject report = analyzeToJson(tempDir, planFile);
        JsonObject query = report.getJsonArray("queries").getJsonObject(0);
        assertEquals("java-types", query.getString("id"));
        assertEquals(2, query.getInteger("count"), report.toString());
        assertEquals(2, report.getJsonObject("matchesPerFileType").getInteger("java"));
    }

    @Test
    public void testAnalyzeWithJsonPlanFile(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        createSampleProject(tempDir);
        Path planFile = Files.writeString(planDir.resolve("plan.json"), """
                {"name": "json plan", "queries": [{"id": "java-classes", "query": "find all java.class"}]}
                """);
        JsonObject report = analyzeToJson(tempDir, planFile);
        assertEquals("json plan", report.getString("plan"));
        assertEquals("java-classes", report.getJsonArray("queries").getJsonObject(0).getString("id"));
    }

    @Test
    public void testScannerOfAPlanQuery(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        createSampleProject(tempDir);
        Path planFile = Files.writeString(planDir.resolve("plan.yml"), """
                name: scanners
                queries:
                  - id: java-classes
                    query: find all java.class
                    scanner: treesitter
                  - id: java-classes-maven
                    query: find all java.class
                    scanner: maven
                """);
        JsonObject report = analyzeToJson(tempDir, planFile);
        JsonArray queries = report.getJsonArray("queries");
        assertEquals("treesitter", queries.getJsonObject(0).getString("scanner"));
        assertTrue(queries.getJsonObject(0).getInteger("count") > 0, report.toString());
        // The scanner of the query does not support it: the query is invalid, no other scanner is used
        JsonObject maven = queries.getJsonObject(1);
        assertEquals(0, maven.getInteger("count"));
        assertEquals("the scanner 'maven' does not support the clause java.class (find all)", maven.getString("error"));
        assertEquals(1, report.getInteger("invalidQueries"));
    }

    @Test
    public void testMapToOutputs(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        // F2 of #472: mapTo turns the matches of each query into a value of migration-spec.yaml.
        // Gradle: the Maven effective model cannot be built in the MCP test (aether LinkageError).
        Files.writeString(tempDir.resolve("build.gradle"), """
                plugins {
                    id 'java'
                    id 'org.springframework.boot' version '3.5.3'
                }
                java {
                    toolchain {
                        languageVersion = JavaLanguageVersion.of(21)
                    }
                }
                """);
        Path src = Files.createDirectories(tempDir.resolve("src/main/java/com/example"));
        Files.writeString(src.resolve("TaskController.java"), """
                package com.example;

                import org.springframework.web.bind.annotation.RestController;

                @RestController
                public class TaskController {
                }
                """);
        Files.writeString(src.resolve("TaskService.java"), """
                package com.example;

                import org.springframework.stereotype.Service;

                @Service
                public class TaskService {
                }
                """);
        Path plan = Files.writeString(planDir.resolve("plan.yml"), """
                precondition: find application.framework is 'spring-boot'
                queries:
                  - id: build-tool
                    query: find application.buildtool
                    scanner: application
                    mapTo:
                      - {from: result.name, to: source_technology.build_tool}
                  - id: spring-boot-version
                    query: find application.framework.version is 'spring-boot'
                    scanner: application
                    mapTo:
                      - {from: result.version, to: source_technology.spring_boot_version}
                  - id: java-version
                    query: find application.java.version
                    scanner: application
                    mapTo:
                      - {from: result.version, to: source_technology.java_version}
                      - {from: result.versoin, to: source_technology.java_version_typo}
                  - id: spring-web
                    query: find java.annotation is 'org.springframework.web.bind.annotation.RestController'
                    mapTo:
                      - {from: exists, to: detected_features.spring_web}
                  - id: spring-kafka
                    query: find java.import is 'org.springframework.kafka.*'
                    mapTo:
                      - {from: exists, to: detected_features.spring_kafka}
                  - id: components
                    query: find java.annotation is 'RestController' OR find java.annotation is 'Service'
                    mapTo:
                      - {from: complexity, to: metadata.complexity}
                      - {from: count, to: metadata.components}
                  - id: java-classes
                    query: find all java.class
                """);

        JsonObject report = analyzeToJson(tempDir, plan);
        JsonObject outputs = report.getJsonObject("outputs");
        assertNotNull(outputs, report.toString());
        assertEquals("Gradle", outputs.getString("source_technology.build_tool"), outputs.toString());
        assertEquals("3.5.3", outputs.getString("source_technology.spring_boot_version"), outputs.toString());
        assertEquals("21", outputs.getString("source_technology.java_version"), outputs.toString());
        assertEquals(true, outputs.getBoolean("detected_features.spring_web"), outputs.toString());
        // No match is an answer: false
        assertEquals(false, outputs.getBoolean("detected_features.spring_kafka"), outputs.toString());
        assertEquals("low", outputs.getString("metadata.complexity"), outputs.toString());
        assertEquals(2, outputs.getInteger("metadata.components"), outputs.toString());
        // No value: the field is not in the outputs, and the warning tells why
        assertFalse(outputs.containsKey("source_technology.java_version_typo"), outputs.toString());
        assertEquals(List.of("java-version: the match java-version has no field result.versoin"),
                report.getJsonArray("warnings").getList(), report.toString());
    }

    @Test
    public void testSpringQuarkusPlanningPlan(@TempDir Path tempDir) throws IOException {
        // The plan shipped for the planning module of the migration skill (#472): every field of the MVP has a value.
        // Gradle: the Maven effective model cannot be built in the MCP test (aether LinkageError).
        Files.writeString(tempDir.resolve("build.gradle"), """
                plugins {
                    id 'java'
                    id 'org.springframework.boot' version '3.5.3'
                }
                java {
                    sourceCompatibility = '17'
                }
                """);
        Path src = Files.createDirectories(tempDir.resolve("src/main/java/com/example"));
        Files.writeString(src.resolve("TaskController.java"), """
                package com.example;

                import org.springframework.kafka.annotation.KafkaListener;
                import org.springframework.web.bind.annotation.RestController;

                @RestController
                public class TaskController {

                    @KafkaListener(topics = "tasks")
                    void onTask(String task) {
                    }
                }
                """);
        Path plan = Path.of("skills/analyze/plans/spring-quarkus-planning.yml");
        assertTrue(Files.exists(plan), plan.toAbsolutePath().toString());

        JsonObject report = analyzeToJson(tempDir, plan.toAbsolutePath());
        assertNull(report.getValue("warnings"), report.toString());
        assertEquals(new JsonObject()
                .put("source_technology.build_tool", "Gradle")
                .put("source_technology.spring_boot_version", "3.5.3")
                .put("source_technology.java_version", "17")
                .put("detected_features.spring_web", true)
                .put("detected_features.spring_data_jpa", false)
                .put("detected_features.spring_security", false)
                .put("detected_features.spring_kafka", true)
                .put("detected_features.spring_rabbitmq", false)
                .put("detected_features.spring_jms", false)
                .put("detected_features.spring_scheduled", false)
                .put("detected_features.spring_cache", false)
                .put("metadata.complexity", "low"),
                report.getJsonObject("outputs"));
    }

    @Test
    public void testNoOutputsWhenThePreconditionIsNotMet(@TempDir Path tempDir, @TempDir Path planDir)
            throws IOException {
        Files.writeString(tempDir.resolve("build.gradle"), """
                plugins {
                    id 'java'
                    id 'org.springframework.boot' version '3.5.3'
                }
                """);
        Path plan = Files.writeString(planDir.resolve("plan.yml"), """
                precondition: find application.framework is 'quarkus'
                queries:
                  - id: build-tool
                    query: find application.buildtool
                    scanner: application
                    mapTo:
                      - {from: result.name, to: source_technology.build_tool}
                """);

        JsonObject report = analyzeToJson(tempDir, plan);
        assertEquals("PRECONDITION_NOT_MET", report.getString("status"));
        assertNull(report.getValue("outputs"), report.toString());
        assertNull(report.getValue("warnings"), report.toString());
    }

    @Test
    public void testMigrationSpecReport(@TempDir Path tempDir, @TempDir Path targetDir) throws IOException {
        // F3 of #472: the outputs of the plan written to migration-spec.yaml, next to the JSON report.
        // The skill may have written the file before: its fields are kept.
        Files.writeString(tempDir.resolve("build.gradle"), """
                plugins {
                    id 'java'
                    id 'org.springframework.boot' version '3.5.3'
                }
                java {
                    sourceCompatibility = '17'
                }
                """);
        Path src = Files.createDirectories(tempDir.resolve("src/main/java/com/example"));
        Files.writeString(src.resolve("TaskListener.java"), """
                package com.example;

                import org.springframework.kafka.annotation.KafkaListener;

                public class TaskListener {
                }
                """);
        Path jsonFile = targetDir.resolve("quarkit-analyze.json");
        Path specFile = targetDir.resolve("migration-spec.yaml");
        Files.writeString(specFile, """
                project:
                  name: "demo-quarkus"
                detected_features:
                  spring_kafka: false
                  view_layer: true
                decisions:
                  strategy: "full-quarkus"
                """);

        // The plan packaged in the JAR, by its name
        McpAssured.newConnectedStreamableClient().when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query",
                        "spring-quarkus-planning.yml", "output_path", jsonFile.toString(), "report_type",
                        "migration-spec"),
                        toolResponse -> {
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            String text = toolResponse.firstContent().asText().text();
                            assertTrue(text.contains("\noutputPath: " + jsonFile + ", " + specFile + "\n"), text);
                        })
                .thenAssertResults();

        JsonNode spec = new YAMLMapper().readTree(specFile.toFile());
        assertEquals("Gradle", spec.at("/source_technology/build_tool").asText(), spec.toString());
        assertEquals("3.5.3", spec.at("/source_technology/spring_boot_version").asText(), spec.toString());
        assertEquals("17", spec.at("/source_technology/java_version").asText(), spec.toString());
        assertTrue(spec.at("/detected_features/spring_kafka").asBoolean(), spec.toString());
        assertFalse(spec.at("/detected_features/spring_web").asBoolean(), spec.toString());
        assertEquals("low", spec.at("/metadata/complexity").asText(), spec.toString());
        // The fields of the skill are kept
        assertEquals("demo-quarkus", spec.at("/project/name").asText(), spec.toString());
        assertTrue(spec.at("/detected_features/view_layer").asBoolean(), spec.toString());
        assertEquals("full-quarkus", spec.at("/decisions/strategy").asText(), spec.toString());
        // No other report
        assertFalse(Files.exists(targetDir.resolve("quarkit-analyze.yaml")));
    }

    @Test
    public void testNoMigrationSpecWhenThePreconditionIsNotMet(@TempDir Path tempDir, @TempDir Path targetDir)
            throws IOException {
        Files.writeString(tempDir.resolve("build.gradle"), """
                plugins {
                    id 'java'
                    id 'io.quarkus'
                }
                """);
        Path jsonFile = targetDir.resolve("quarkit-analyze.json");
        Path specFile = targetDir.resolve("migration-spec.yaml");
        String existing = """
                decisions:
                  strategy: "full-quarkus"
                """;
        Files.writeString(specFile, existing);
        Path plan = Path.of("skills/analyze/plans/spring-quarkus-planning.yml").toAbsolutePath();

        McpAssured.newConnectedStreamableClient().when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", plan.toString(),
                        "output_path", jsonFile.toString(), "report_type", "migration-spec"),
                        toolResponse -> {
                            assertTrue(toolResponse.isError(), toolResponse.toString());
                            String text = toolResponse.firstContent().asText().text();
                            assertTrue(text.startsWith("Nothing written to '" + specFile
                                    + "': the application does not meet the precondition of the plan: "
                                    + "find application.framework is 'spring-boot'. "),
                                    text);
                            assertTrue(text.endsWith("The JSON analyze report has been saved to the file: " + jsonFile),
                                    text);
                        })
                .thenAssertResults();

        // The JSON report tells why, the spec does not change
        assertTrue(Files.isRegularFile(jsonFile));
        assertEquals(existing, Files.readString(specFile));
    }

    @Test
    public void testValueQueriesOfTheJavaAppPlan(@TempDir Path tempDir) throws IOException {
        // The plan shipped with the analyze skill, on a small Spring Boot project.
        // Gradle: the Maven effective model cannot be built in the MCP test (aether LinkageError).
        Files.writeString(tempDir.resolve("build.gradle"), """
                plugins {
                    id 'java'
                    id 'org.springframework.boot' version '3.5.3'
                }
                """);
        Path src = Files.createDirectories(tempDir.resolve("src/main/java/com/example"));
        Files.writeString(src.resolve("TaskController.java"), """
                package com.example;

                import org.springframework.scheduling.annotation.Scheduled;
                import org.springframework.web.bind.annotation.RestController;

                @RestController
                public class TaskController {

                    @Scheduled(fixedRate = 1000)
                    void tick() {
                    }
                }
                """);
        Files.writeString(src.resolve("Task.java"), """
                package com.example;

                import jakarta.persistence.*;

                @Entity
                public class Task {
                }
                """);
        Files.writeString(src.resolve("LegacyTask.java"), """
                package com.example;

                import javax.persistence.Entity;

                @Entity
                public class LegacyTask {
                }
                """);
        Files.writeString(src.resolve("TaskRepository.java"), """
                package com.example;

                import org.springframework.data.domain.Page;
                import org.springframework.data.jpa.repository.JpaRepository;

                public interface TaskRepository extends JpaRepository<Task, Long> {
                }
                """);
        Path plan = Path.of("skills/analyze/plans/java-app-v2.yml");
        assertTrue(Files.exists(plan), plan.toAbsolutePath().toString());

        JsonObject report = analyzeToJson(tempDir, plan.toAbsolutePath());
        assertTrue(report.getJsonObject("precondition").getBoolean("matched"), report.toString());

        // Each query with a value runs on tree-sitter and returns only the matching results
        Map<String, Integer> expected = Map.of(
                "spring-rest-controllers", 1,
                "jpa-entities", 2,
                "spring-scheduled", 1,
                "spring-data-imports", 2,
                "spring-security-imports", 0);
        JsonArray queries = report.getJsonArray("queries");
        expected.forEach((id, count) -> {
            JsonObject query = queries.stream().map(JsonObject.class::cast)
                    .filter(q -> id.equals(q.getString("id"))).findFirst()
                    .orElseThrow(() -> new AssertionError("no query " + id + " in " + report));
            assertNull(query.getString("error"), query.toString());
            assertEquals("treesitter", query.getString("scanner"), query.toString());
            assertEquals(count, query.getInteger("count"), query.toString());
        });
    }

    @Test
    public void testPlanPreconditionMatched(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        createSampleProject(tempDir);
        Path planFile = Files.writeString(planDir.resolve("plan.yml"), """
                name: precondition
                precondition: find all java.class
                queries:
                  - id: properties
                    query: find all properties
                """);
        JsonObject report = analyzeToJson(tempDir, planFile);
        assertEquals("FOUND", report.getString("status"));
        JsonObject precondition = report.getJsonObject("precondition");
        assertEquals("find all java.class", precondition.getString("query"));
        assertTrue(precondition.getBoolean("matched"), report.toString());
        assertEquals("treesitter", precondition.getString("scanner"));
        assertTrue(precondition.getInteger("count") > 0);
        assertEquals(1, report.getJsonArray("queries").size());
    }

    @Test
    public void testPlanPreconditionNotMet(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        // No Java file: the precondition is not met, the queries are not run but the report is saved
        Files.createDirectories(tempDir.resolve("src/main/resources"));
        Files.writeString(tempDir.resolve("src/main/resources/application.properties"), "server.port=8081\n");
        Path planFile = Files.writeString(planDir.resolve("plan.yml"), """
                name: precondition
                precondition: find all java.class
                queries:
                  - id: properties
                    query: find all properties
                """);
        Path outputFile = tempDir.resolve("quarkit-analyze.json");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", planFile.toString()),
                        toolResponse -> {
                            // Not an error: the project does not meet the precondition
                            assertFalse(toolResponse.isError(), toolResponse.toString());
                            assertEquals(
                                    """
                                            status: PRECONDITION_NOT_MET
                                            plan: precondition
                                            precondition: find all java.class (not met)
                                            summary: Precondition not met in project '%s': find all java.class. The 1 query(ies) of the plan were not run
                                            projectPath: %s
                                            outputPath: %s
                                            totalMatches: 0
                                            invalidQueries: 0
                                            matchesPerFileType: none"""
                                            .formatted(tempDir, tempDir, outputFile),
                                    toolResponse.firstContent().asText().text());
                        })
                .thenAssertResults();

        JsonObject report = new JsonObject(Files.readString(outputFile));
        assertEquals("PRECONDITION_NOT_MET", report.getString("status"));
        assertFalse(report.getJsonObject("precondition").getBoolean("matched"));
        assertEquals(0, report.getJsonArray("queries").size());
    }

    @Test
    public void testPlanPreconditionWithAnd(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        // With AND, each clause must have at least one match: e.g. find all java.class means count(java.class) > 0
        Files.createDirectories(tempDir.resolve("src/main/java/demo"));
        Files.writeString(tempDir.resolve("src/main/java/demo/Hello.java"), "package demo; public class Hello {}");
        Path met = Files.writeString(planDir.resolve("met.yml"), """
                precondition: find all java.class AND find all java.class
                queries:
                  - {id: java-classes, query: find all java.class}
                """);
        // No interface in the project: the second clause has no match
        Path notMet = Files.writeString(planDir.resolve("not-met.yml"), """
                precondition: find all java.class AND find all java.interface
                queries:
                  - {id: java-classes, query: find all java.class}
                """);

        JsonObject report = analyzeToJson(tempDir, met);
        assertTrue(report.getJsonObject("precondition").getBoolean("matched"), report.toString());
        assertEquals(1, report.getJsonArray("queries").size());

        report = analyzeToJson(tempDir, notMet);
        assertEquals("PRECONDITION_NOT_MET", report.getString("status"));
        // The matches of the clause which matched are kept, to show why
        assertEquals(1, report.getJsonObject("precondition").getInteger("count"), report.toString());
        assertEquals(0, report.getJsonArray("queries").size());
    }

    @Test
    public void testApplicationBuildTool(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        createSampleProject(tempDir);
        Files.writeString(tempDir.resolve("pom.xml"), "<project/>");
        Files.createDirectories(tempDir.resolve(".mvn/wrapper"));
        Files.writeString(tempDir.resolve(".mvn/wrapper/maven-wrapper.properties"),
                "distributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.4/apache-maven-3.9.4-bin.zip\n");
        // The build tool is the precondition and a query of the plan: the application scanner is chosen, whatever the
        // scanner of the plan
        Path planFile = Files.writeString(planDir.resolve("plan.yml"), """
                name: build tool
                scanner: treesitter
                precondition: find application.buildtool is 'Maven'
                queries:
                  - id: build-tool
                    query: find application.buildtool
                """);
        JsonObject report = analyzeToJson(tempDir, planFile);
        assertTrue(report.getJsonObject("precondition").getBoolean("matched"), report.toString());
        assertEquals("application", report.getJsonObject("precondition").getString("scanner"));
        JsonObject query = report.getJsonArray("queries").getJsonObject(0);
        assertEquals("application", query.getString("scanner"));
        // The match is serialized as a JSON object with its fields
        JsonObject buildTool = query.getJsonArray("matches").getJsonObject(0).getJsonObject("result");
        assertEquals("Maven", buildTool.getString("name"));
        assertEquals("3.9.4", buildTool.getString("version"));
        assertEquals(1, report.getJsonObject("matchesPerFileType").getInteger("application"));

        // A Gradle precondition is not met: the queries are not run
        Path gradlePlan = Files.writeString(planDir.resolve("gradle.yml"), """
                precondition: find application.buildtool is 'Gradle'
                queries:
                  - {id: build-tool, query: find application.buildtool}
                """);
        assertEquals("PRECONDITION_NOT_MET", analyzeToJson(tempDir, gradlePlan).getString("status"));
    }

    @Test
    public void testApplicationFrameworkAndJavaVersionGradle(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        // A Gradle project: the frameworks are detected from the build.gradle (the Maven scanner cannot run in the
        // tests, see testApplicationBuildTool)
        createSampleProject(tempDir);
        Files.writeString(tempDir.resolve("build.gradle"), """
                plugins {
                  id 'java'
                  id 'org.springframework.boot' version '3.5.9'
                }
                dependencies {
                  implementation 'org.springframework.boot:spring-boot-starter-web'
                }
                """);
        Path planFile = Files.writeString(planDir.resolve("plan.yml"), """
                name: framework
                scanner: treesitter
                precondition: find application.framework is 'spring-boot' AND find all java.class
                queries:
                  - id: frameworks
                    query: find application.framework.version
                  - id: java-version
                    query: find application.java.version
                """);
        JsonObject report = analyzeToJson(tempDir, planFile);

        // Precondition
        assertTrue(report.getJsonObject("precondition").getBoolean("matched"), report.toString());

        // Check query result: application
        JsonObject query = report.getJsonArray("queries").getJsonObject(0);
        assertEquals("application", query.getString("scanner"));
        JsonObject framework = query.getJsonArray("matches").getJsonObject(0).getJsonObject("result");
        assertEquals("spring-boot", framework.getString("name"), report.toString());
        assertEquals("3.5.9", framework.getString("version"));
        assertEquals("build.gradle", framework.getJsonObject("location").getString("file"));
        assertEquals(3, framework.getJsonObject("location").getJsonObject("start").getInteger("line"));
        assertEquals("plugin org.springframework.boot:3.5.9", framework.getString("description"));

        // Check query result: No Java level declared in the build.gradle
        JsonObject javaVersion = report.getJsonArray("queries").getJsonObject(1);
        JsonObject javaVersionMatch = javaVersion.getJsonArray("matches").getJsonObject(0).getJsonObject("result");
        assertEquals("unknown", javaVersionMatch.getString("version"), report.toString());
        // Not set: the location is only the build file
        assertEquals("build.gradle", javaVersionMatch.getJsonObject("location").getString("file"));
        assertTrue(!javaVersionMatch.getJsonObject("location").containsKey("start"), report.toString());
        assertEquals("not set (Gradle default: the JDK running Gradle)", javaVersionMatch.getString("description"));

        // A Quarkus precondition is not met
        Path quarkusPlan = Files.writeString(planDir.resolve("quarkus.yml"), """
                precondition: find application.framework is 'quarkus'
                queries:
                  - {id: frameworks, query: find application.framework}
                """);
        assertEquals("PRECONDITION_NOT_MET", analyzeToJson(tempDir, quarkusPlan).getString("status"));
    }

    @Test
    public void testClauseNotSupportedByAnyScanner(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        createSampleProject(tempDir);
        // No scanner supports application.packaging: an error, not "no match"
        Path query = Files.writeString(planDir.resolve("query.yml"), """
                queries:
                  - {id: packaging, query: find application.packaging}
                  - {id: java-classes, query: find all java.class}
                """);
        JsonObject report = analyzeToJson(tempDir, query);
        JsonObject framework = report.getJsonArray("queries").getJsonObject(0);
        assertEquals("no scanner supports the clause application.packaging (find)",
                framework.getString("error"), report.toString());
        assertNull(framework.getString("scanner"));
        assertEquals(1, report.getInteger("invalidQueries"));
        assertTrue(report.getJsonArray("queries").getJsonObject(1).getInteger("count") > 0);

        // In a precondition: it cannot be evaluated, which is not "not met". The queries are not run, with the reason
        Path precondition = Files.writeString(planDir.resolve("precondition.yml"), """
                precondition: find application.packaging AND find all java.class
                queries:
                  - {id: java-classes, query: find all java.class}
                """);
        report = analyzeToJson(tempDir, precondition);
        assertEquals("PRECONDITION_ERROR", report.getString("status"));
        assertFalse(report.getJsonObject("precondition").getBoolean("matched"));
        assertEquals("no scanner supports the clause application.packaging (find)",
                report.getJsonObject("precondition").getString("error"));
        assertTrue(report.getString("summary").startsWith("Precondition cannot be evaluated in project '" + tempDir
                + "': no scanner supports the clause application.packaging (find). "), report.toString());
        assertEquals(0, report.getJsonArray("queries").size());
    }

    @Test
    public void testAnalyzeWithInvalidPlanFile(@TempDir Path tempDir) throws IOException {
        Path missing = tempDir.resolve("missing.yml");
        // A plan of the former format: plain strings without id
        Path former = Files.writeString(tempDir.resolve("former.yml"), "name: former\nqueries:\n  - find all java.class\n");

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", missing.toString()),
                        toolResponse -> {
                            assertTrue(toolResponse.isError(), toolResponse.toString());
                            assertEquals("Plan file not found: " + missing, toolResponse.firstContent().asText().text());
                        })
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", former.toString()),
                        toolResponse -> {
                            assertTrue(toolResponse.isError(), toolResponse.toString());
                            assertTrue(toolResponse.firstContent().asText().text().startsWith("Invalid plan file " + former
                                    + ": query #1 (find all java.class) must be an object with an 'id' and a 'query'"),
                                    toolResponse.toString());
                        })
                .thenAssertResults();
        // No report is saved when the plan cannot be read
        assertFalse(Files.exists(tempDir.resolve("quarkit-analyze.json")));
    }

    @Test
    public void testMarkdownReportOfAPlan(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        createSampleProject(tempDir);
        Path planFile = Files.writeString(planDir.resolve("plan.yml"), PLAN);

        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", planFile.toString(),
                        "report_type", "md"),
                        toolResponse -> assertFalse(toolResponse.isError(), toolResponse.toString()))
                .thenAssertResults();

        // The queries are listed by id, and the sections are filled from the matches of the plan queries
        String markdown = Files.readString(tempDir.resolve("quarkit-analyze.md"));
        assertTrue(markdown.contains("\n## Plan\nPlan to analyze the sample project\n"), markdown);
        assertTrue(markdown.contains("\n- java-classes: "), markdown);
        assertTrue(markdown.contains("\n- bad: query cannot be parsed"), markdown);
        assertTrue(markdown.contains("\n- Hello (class)\n"), markdown);
        assertTrue(markdown.contains("\n- Greeter (interface)\n"), markdown);
        assertTrue(markdown.contains("\n- @java.lang.Deprecated: 2\n"), markdown);
        assertTrue(markdown.contains("\n- server.port=8081\n"), markdown);
    }

    @Test
    public void testPreconditionWithAndAndOr(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        // A Gradle Quarkus project with Java classes
        createSampleProject(tempDir);
        Files.writeString(tempDir.resolve("build.gradle"), """
                plugins {
                  id 'java'
                  id 'io.quarkus' version '3.20.0'
                }
                """);
        // (spring-boot AND java.class) OR Maven: false for this project, only the java.class clause has matches
        Path planFile = Files.writeString(planDir.resolve("plan.yml"),
                """
                        precondition: find application.framework is 'spring-boot' AND find all java.class OR find application.buildtool is 'Maven'
                        queries:
                          - {id: java-classes, query: find all java.class}
                        """);
        assertEquals("PRECONDITION_NOT_MET", analyzeToJson(tempDir, planFile).getString("status"));
    }

    @Test
    public void testPreconditionWithATypoIsAnError(@TempDir Path tempDir, @TempDir Path planDir) throws IOException {
        // A Spring Boot project
        createSampleProject(tempDir);
        Files.writeString(tempDir.resolve("build.gradle"), """
                plugins {
                  id 'java'
                  id 'org.springframework.boot' version '3.5.9'
                }
                """);
        // Typo in the symbol: no scanner supports it. The project is Spring Boot: the status must not say "not met"
        Path planFile = Files.writeString(planDir.resolve("plan.yml"), """
                precondition: find application.framwork is 'spring-boot'
                queries:
                  - {id: java-classes, query: find all java.class}
                """);
        JsonObject report = analyzeToJson(tempDir, planFile);
        assertEquals("PRECONDITION_ERROR", report.getString("status"), report.toString());
        assertTrue(report.getJsonObject("precondition").getString("error").contains("application.framwork"),
                report.toString());

        // The response of the server, without return_json, tells it too
        McpAssured.newConnectedStreamableClient().when()
                .toolsCall("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", planFile.toString()),
                        toolResponse -> {
                            String text = toolResponse.firstContent().asText().text();
                            assertTrue(text.startsWith("status: PRECONDITION_ERROR\n"), text);
                            assertTrue(text.contains("\nprecondition: find application.framwork is 'spring-boot' (error)\n"),
                                    text);
                        })
                .thenAssertResults();
    }

    /**
     * The match of the class Hello of the sample project: its location, 1-based, the end exclusive.
     */
    private static void assertHelloClass(JsonObject match) {
        JsonObject location = match.getJsonObject("result").getJsonObject("location");
        assertEquals("src/main/java/demo/Hello.java", location.getString("file"), match.toString());
        assertEquals(new JsonObject().put("line", 1).put("column", 28), location.getJsonObject("start"));
        assertEquals(new JsonObject().put("line", 1).put("column", 33), location.getJsonObject("end"));
        assertEquals("Hello", location.getString("text"));
    }
}
