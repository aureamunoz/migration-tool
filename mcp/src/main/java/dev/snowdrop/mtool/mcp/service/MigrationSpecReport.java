package dev.snowdrop.mtool.mcp.service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;

import dev.snowdrop.mtool.mcp.AnalyzeTools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;

/**
 * F3 of #472: writes the {@code outputs} of the analyze report (the values computed with the {@code mapTo} of the plan
 * queries) to {@code migration-spec.yaml}, the contract between the modules of the {@code migrate-spring-to-quarkus}
 * skill.
 * <p>
 * The file is {@value #FILE_NAME}, next to the JSON report. When it exists, only the fields of the {@code outputs} are
 * replaced: the other fields (written by the skill, e.g. {@code decisions}) are kept.
 */
@ApplicationScoped
public class MigrationSpecReport implements ReportGenerator {

    public static final String FILE_NAME = "migration-spec.yaml";

    // Keeps the style of a file written by hand: no "---" at the start, quotes only when needed (java_version: "21"
    // stays a string), and a multi-line text as a block ("|"). The comments of an existing file are lost.
    private static final YAMLMapper YAML_MAPPER = YAMLMapper.builder()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
            .enable(YAMLGenerator.Feature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
            .enable(YAMLGenerator.Feature.LITERAL_BLOCK_STYLE)
            .build();

    @Override
    public String name() {
        return "migration-spec";
    }

    @Override
    public List<String> types() {
        return List.of("migration-spec");
    }

    @Override
    public Path path(Path jsonPath) {
        return jsonPath.resolveSibling(FILE_NAME);
    }

    /**
     * Why the report has no value: the agent can tell the user without reading the JSON report.
     */
    @Override
    public Optional<String> whyNoContent(JsonNode report) {
        JsonNode outputs = report.path("outputs");
        return outputs.isObject() && !outputs.isEmpty() ? Optional.empty() : Optional.of(noValueReason(report));
    }

    /**
     * @throws IllegalArgumentException when the report has no value, see {@link #whyNoContent(JsonNode)}
     */
    @Override
    public String generate(JsonNode report, String existing) throws IOException {
        Optional<String> noContent = whyNoContent(report);
        if (noContent.isPresent()) {
            throw new IllegalArgumentException(noContent.get());
        }
        ObjectNode spec = read(existing);
        for (Map.Entry<String, JsonNode> output : report.path("outputs").properties()) {
            set(spec, output.getKey(), output.getValue());
        }
        return YAML_MAPPER.writeValueAsString(spec);
    }

    private static String noValueReason(JsonNode report) {
        JsonNode precondition = report.path("precondition");
        return switch (report.path("status").asText()) {
            case AnalyzeTools.STATUS_PRECONDITION_NOT_MET -> "the application does not meet the precondition of the plan: "
                    + precondition.path("query").asText();
            case AnalyzeTools.STATUS_PRECONDITION_ERROR -> "the precondition of the plan cannot be evaluated: "
                    + precondition.path("error").asText();
            default -> report.path("outputs").isObject()
                    ? "no field has a value: " + warnings(report)
                    : "no query has a mapTo: use a plan with mapTo, e.g. spring-quarkus-planning.yml";
        };
    }

    private static List<String> warnings(JsonNode report) {
        List<String> warnings = new ArrayList<>();
        report.path("warnings").forEach(warning -> warnings.add(warning.asText()));
        return warnings;
    }

    /**
     * The existing file, or an empty spec when there is no file or the file is empty.
     */
    private static ObjectNode read(String existing) throws IOException {
        JsonNode node = existing == null ? null : YAML_MAPPER.readTree(existing);
        if (node == null || node.isMissingNode() || node.isNull()) {
            return YAML_MAPPER.createObjectNode();
        }
        if (!node.isObject()) {
            throw new IOException("the existing " + FILE_NAME + " is not a mapping of fields");
        }
        return (ObjectNode) node;
    }

    /**
     * Sets the field {@code path} (e.g. {@code detected_features.spring_kafka}) of the spec: a missing section, or a
     * section which is not a mapping, is replaced by a new one.
     */
    private static void set(ObjectNode spec, String path, JsonNode value) {
        String[] names = path.split("\\.");
        ObjectNode section = spec;
        for (int i = 0; i < names.length - 1; i++) {
            JsonNode child = section.get(names[i]);
            section = child instanceof ObjectNode object ? object : section.putObject(names[i]);
        }
        section.set(names[names.length - 1], value);
    }
}
