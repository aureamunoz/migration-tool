package dev.snowdrop.mtool.mcp.service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * YAML report: the JSON analyze report converted as is to YAML.
 * <p>
 * To lay out the YAML differently later, use a Qute template as {@link MarkdownReport} does: add a template record
 * {@code report} rendering {@code templates/YamlReport/report.yml} (the suffix {@code yml} must be added to
 * {@code quarkus.qute.suffixes}) and return its {@code render()} from {@link #generate(JsonNode, String)}.
 */
@ApplicationScoped
public class YamlReport implements ReportGenerator {

    public static final String EXTENSION = ".yml";

    private static final YAMLMapper YAML_MAPPER = new YAMLMapper();

    @Override
    public String name() {
        return "YAML";
    }

    @Override
    public List<String> types() {
        return List.of("yaml", "yml");
    }

    @Override
    public Path path(Path jsonPath) {
        return ReportService.pathFor(jsonPath, EXTENSION);
    }

    @Override
    public String generate(JsonNode report, String existing) throws IOException {
        return YAML_MAPPER.writeValueAsString(report);
    }
}
