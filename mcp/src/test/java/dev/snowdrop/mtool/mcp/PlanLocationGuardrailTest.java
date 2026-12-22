package dev.snowdrop.mtool.mcp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import io.quarkiverse.mcp.server.test.McpAssured;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The guardrail does not check a plan of the JAR or of a configured quarkit.plans-dir, but checks a path. Here the
 * working directory and the plans directory are outside quarkit.allowed-dirs.
 */
@QuarkusTest
@TestProfile(PlanLocationGuardrailTest.PlansDirOutsideAllowedDirs.class)
public class PlanLocationGuardrailTest {

    static final String PLANS_DIR = "target/guardrail-plans";

    static final String PLAN = """
            name: my-plan
            queries:
              - id: java-classes
                query: find all java.class
            """;

    static void assertAccepted(Path project, String query) {
        McpAssured.newConnectedStreamableClient().when()
                .toolsCall("quarkit_analyze", Map.of("project_path", project.toString(), "query", query,
                        "return_json", true),
                        toolResponse -> assertFalse(toolResponse.isError(), toolResponse.toString()))
                .thenAssertResults();
    }

    static void assertDenied(Path project, String query) {
        McpAssured.newConnectedStreamableClient().when()
                .toolsCall("quarkit_analyze", Map.of("project_path", project.toString(), "query", query,
                        "return_json", true),
                        toolResponse -> {
                            assertTrue(toolResponse.isError(), toolResponse.toString());
                            String text = toolResponse.firstContent().asText().text();
                            assertTrue(text.startsWith("Access denied"), text);
                        })
                .thenAssertResults();
    }

    @Test
    public void aBuiltInPlanIsNotChecked(@TempDir Path project) {
        assertAccepted(project, "java-app-v2.yml");
    }

    @Test
    public void aPlanOfThePlansDirIsNotChecked(@TempDir Path project) {
        assertAccepted(project, "my-plan.yml");
    }

    @Test
    public void aPathIsChecked(@TempDir Path project) {
        // The same file, given as a path: it is outside the allowed directories
        assertDenied(project, PLANS_DIR + "/my-plan.yml");
    }

    public static class PlansDirOutsideAllowedDirs implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            try {
                Path dir = Files.createDirectories(Path.of(PLANS_DIR));
                Files.writeString(dir.resolve("my-plan.yml"), PLAN);
                return Map.of("quarkit.allowed-dirs", "${java.io.tmpdir}",
                        "quarkit.plans-dir", dir.toAbsolutePath().toString());
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
