package dev.snowdrop.mtool.mcp;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.snowdrop.mtool.mcp.AnalyzeTools.Outputs;
import dev.snowdrop.mtool.mcp.AnalyzeTools.ParsedQuery;
import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.MapTo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutputsTest {

    @Test
    void aQueryInErrorGivesAWarningForEachField() {
        ParsedQuery query = new ParsedQuery("spring-boot-version", "find application.framework.version", null,
                "application", List.of(), "the scanner failed",
                List.of(new MapTo("result.version", "source_technology.spring_boot_version"),
                        new MapTo("result.name", "source_technology.framework")));
        Outputs outputs = Outputs.of(List.of(query));

        outputs.failed(query);

        assertTrue(outputs.values().isEmpty(), outputs.values().toString());
        assertEquals(List.of(
                "spring-boot-version: the query failed, no value for source_technology.spring_boot_version",
                "spring-boot-version: the query failed, no value for source_technology.framework"),
                outputs.warnings());
    }
}
