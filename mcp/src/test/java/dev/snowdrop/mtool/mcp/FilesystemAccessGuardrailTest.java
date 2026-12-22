package dev.snowdrop.mtool.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.Map;
import java.util.stream.Stream;

import io.quarkiverse.mcp.server.test.McpAssured;
import io.quarkiverse.mcp.server.test.McpAssured.McpStreamableTestClient;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests of the {@link FilesystemAccessGuardrail}, through the MCP tools using it: quarkit_analyze (arguments project_path
 * and output_path) and quarkit_validate (arguments target and source).
 * <p>
 * The test profile allows "." (the mcp module) and ${java.io.tmpdir} (where the @TempDir folders are created): see
 * %test.quarkit.allowed-dirs in application.properties.
 */
@QuarkusTest
public class FilesystemAccessGuardrailTest {

    private static final String OUTSIDE = "is outside the allowed directories";

    /**
     * A folder outside the allowed directories: under the root of the filesystem, outside "." and ${java.io.tmpdir}.
     */
    private static Path outside(Path tempDir, String... more) {
        return Paths.get(tempDir.toAbsolutePath().getRoot().toString(), more.length == 0
                ? new String[] { "quarkit-outside-allowed-dirs" }
                : Stream.concat(Stream.of("quarkit-outside-allowed-dirs"), Stream.of(more)).toArray(String[]::new));
    }

    private static void assertRejected(String tool, Map<String, Object> args, String expectedMessage) {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall(tool, args, toolResponse -> {
                    assertTrue(toolResponse.isError(), toolResponse.toString());
                    String text = toolResponse.firstContent().asText().text();
                    assertTrue(text.contains(expectedMessage), text);
                })
                .thenAssertResults();
    }

    private static void assertAccepted(String tool, Map<String, Object> args) {
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall(tool, args, toolResponse -> assertFalse(toolResponse.isError(), toolResponse.toString()))
                .thenAssertResults();
    }

    // --- project_path (quarkit_analyze)

    @Test
    public void testProjectPathOutsideAllowedDirsIsRejected(@TempDir Path tempDir) {
        Path projectPath = outside(tempDir);
        assertRejected("quarkit_analyze", Map.of("project_path", projectPath.toString(), "query", "java class all"),
                "Access denied: path '" + projectPath + "' " + OUTSIDE);
    }

    @Test
    public void testFilesystemRootIsRejected(@TempDir Path tempDir) {
        Path root = tempDir.toAbsolutePath().getRoot();
        assertRejected("quarkit_analyze", Map.of("project_path", root.toString(), "query", "java class all"),
                "Access denied: path '" + root + "' " + OUTSIDE);
    }

    @Test
    public void testProjectPathTraversalIsRejected(@TempDir Path tempDir) {
        assertRejected("quarkit_analyze",
                Map.of("project_path", tempDir.resolve("../..").toString(), "query", "java class all"),
                "path traversal ('..') not permitted in argument 'project_path'");
    }

    @Test
    public void testProjectPathInsideEachAllowedDirIsAccepted(@TempDir Path tempDir) {
        // ${java.io.tmpdir}
        assertAccepted("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all"));
        // "." (the mcp module): return_json, so that no report file is written in the module
        assertAccepted("quarkit_analyze", Map.of("project_path", Path.of("src/test").toAbsolutePath().toString(),
                "query", "java class all", "return_json", true));
    }

    @Test
    public void testSiblingFolderWithTheSamePrefixIsRejected() {
        // The allowed folder ${java.io.tmpdir} (e.g. /var/folders/xx/T) must not allow /var/folders/xx/T-other:
        // the paths are compared by name elements, not as strings
        Path allowed = Paths.get(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
        Path sibling = allowed.resolveSibling(allowed.getFileName() + "-quarkit-other");
        assertRejected("quarkit_analyze", Map.of("project_path", sibling.toString(), "query", "java class all"),
                "Access denied: path '" + sibling + "' " + OUTSIDE);
    }

    @Test
    public void testErrorMessageSuggestsTheDirectoryToAllow(@TempDir Path tempDir) {
        // The suggested directory is made of the first 2 name elements of the rejected path
        Path projectPath = outside(tempDir, "sub", "app");
        String suggested = outside(tempDir, "sub").toString();
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        client.when()
                .toolsCall("quarkit_analyze", Map.of("project_path", projectPath.toString(), "query", "java class all"),
                        toolResponse -> {
                            assertTrue(toolResponse.isError(), toolResponse.toString());
                            String text = toolResponse.firstContent().asText().text();
                            assertTrue(text.contains("java -Dquarkit.allowed-dirs=" + suggested + " -jar"), text);
                            assertTrue(text.contains("QUARKIT_ALLOWED_DIRS=" + suggested + " jbang"), text);
                            assertTrue(text.contains("acp mcp serve -e QUARKIT_ALLOWED_DIRS=" + suggested), text);
                        })
                .thenAssertResults();
    }

    // --- output_path (quarkit_analyze)

    @Test
    public void testOutputPathOutsideAllowedDirsIsRejected(@TempDir Path tempDir) {
        Path outputPath = outside(tempDir, "quarkit-analyze.json");
        assertRejected("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all",
                "output_path", outputPath.toString()),
                "Access denied: path '" + outputPath + "' " + OUTSIDE);
        assertFalse(Files.exists(outputPath), outputPath.toString());
    }

    @Test
    public void testOutputPathTraversalIsRejected(@TempDir Path tempDir) {
        assertRejected("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all",
                "output_path", tempDir.resolve("../quarkit-analyze.json").toString()),
                "path traversal ('..') not permitted in argument 'output_path'");
    }

    @Test
    public void testOutputPathInsideAllowedDirIsAccepted(@TempDir Path tempDir, @TempDir Path outputDir) {
        Path outputPath = outputDir.resolve("reports/analyze.json");
        assertAccepted("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "java class all",
                "output_path", outputPath.toString()));
        assertTrue(Files.exists(outputPath), outputPath.toString());
    }

    // --- query: path of a plan file (quarkit_analyze)

    @Test
    public void testPlanFileOutsideAllowedDirsIsRejected(@TempDir Path tempDir) {
        Path planFile = outside(tempDir, "plan.yml");
        assertRejected("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", planFile.toString()),
                "Access denied: path '" + planFile + "' " + OUTSIDE);
    }

    @Test
    public void testPlanFileTraversalIsRejected(@TempDir Path tempDir) {
        assertRejected("quarkit_analyze", Map.of("project_path", tempDir.toString(),
                "query", tempDir.resolve("../plan.yaml").toString()),
                "path traversal ('..') not permitted in argument 'query'");
    }

    @Test
    public void testUnknownPlanNameGivesTheErrorOfTheTool(@TempDir Path tempDir) {
        // Neither in the working directory nor in the JAR: the guardrail reads nothing, the tool tells it
        assertRejected("quarkit_analyze", Map.of("project_path", tempDir.toString(), "query", "unknown-plan.yml"),
                "Plan not found: 'unknown-plan.yml'");
    }

    @Test
    public void testInlineQueriesAreNotCheckedAsAPath(@TempDir Path tempDir) {
        // Not a plan file: the queries are not a path, even with a '..' or a '/'
        assertAccepted("quarkit_analyze", Map.of("project_path", tempDir.toString(),
                "query", "java class all;properties ..", "return_json", true));
    }

    // --- target and source (quarkit_validate)

    @Test
    public void testValidateTargetOutsideAllowedDirsIsRejected(@TempDir Path tempDir) {
        Path target = outside(tempDir, "quarkus-app");
        assertRejected("quarkit_validate", Map.of("target", target.toString(), "source", tempDir.toString()),
                "Access denied: path '" + target + "' " + OUTSIDE);
    }

    @Test
    public void testValidateSourceOutsideAllowedDirsIsRejected(@TempDir Path tempDir) {
        Path source = outside(tempDir, "spring-app");
        assertRejected("quarkit_validate", Map.of("target", tempDir.toString(), "source", source.toString()),
                "Access denied: path '" + source + "' " + OUTSIDE);
    }

    @Test
    public void testValidateTraversalIsRejected(@TempDir Path tempDir) {
        assertRejected("quarkit_validate",
                Map.of("target", tempDir.toString(), "source", tempDir.resolve("../spring-app").toString()),
                "path traversal ('..') not permitted in argument 'source'");
    }

    // --- Weak spots: these tests describe the desired behavior and fail with the current implementation

    @Disabled("False positive: the guardrail rejects any path containing '..' (String.contains), also a legitimate name "
            + "like 'my..project'. Fix: reject only a name element equal to '..'")
    @Test
    public void testDotsInsideANameAreAccepted(@TempDir Path tempDir) throws IOException {
        Path projectPath = Files.createDirectories(tempDir.resolve("my..project"));
        assertAccepted("quarkit_analyze", Map.of("project_path", projectPath.toString(), "query", "java class all",
                "return_json", true));
    }

    @Disabled("Symbolic links are not resolved (Path.normalize): a link inside an allowed directory pointing outside "
            + "of them is accepted. Fix: compare Path.toRealPath() (of the parent folder for a file which does not exist yet)")
    @Test
    public void testSymbolicLinkPointingOutsideAllowedDirsIsRejected(@TempDir Path tempDir) throws IOException {
        // A folder outside the allowed directories: under the user home (outside "." and ${java.io.tmpdir})
        Path outsideDir = Files.createTempDirectory(Path.of(System.getProperty("user.home")), "quarkit-guardrail-");
        try {
            Path link = Files.createSymbolicLink(tempDir.resolve("link"), outsideDir);
            assertRejected("quarkit_analyze", Map.of("project_path", link.toString(), "query", "java class all",
                    "return_json", true), OUTSIDE);
        } finally {
            try (Stream<Path> paths = Files.walk(outsideDir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        assertEquals(false, Files.exists(outsideDir));
    }
}
