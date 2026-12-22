package dev.snowdrop.mtool.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Without quarkit.plans-dir, a plan of the working directory is checked: here the working directory is outside
 * quarkit.allowed-dirs.
 */
@QuarkusTest
@TestProfile(WorkingDirectoryPlanGuardrailTest.WorkingDirectoryOutsideAllowedDirs.class)
public class WorkingDirectoryPlanGuardrailTest {

    @Test
    public void aPlanOfTheWorkingDirectoryIsChecked(@TempDir Path project) throws IOException {
        Path file = Path.of("guardrail-working-dir-plan.yml");
        try {
            Files.writeString(file, PlanLocationGuardrailTest.PLAN);
            PlanLocationGuardrailTest.assertDenied(project, "guardrail-working-dir-plan.yml");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    public void aBuiltInPlanIsNotChecked(@TempDir Path project) {
        PlanLocationGuardrailTest.assertAccepted(project, "java-app-v2.yml");
    }

    public static class WorkingDirectoryOutsideAllowedDirs implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("quarkit.allowed-dirs", "${java.io.tmpdir}");
        }
    }
}
