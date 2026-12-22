package dev.snowdrop.mtool.mcp.service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Generates a report (Markdown, YAML, ...) from the JSON analyze report. The implementations are CDI beans, found by
 * {@link ReportService} from the {@code report_type} argument of the quarkit_analyze tool.
 */
public interface ReportGenerator {

    /**
     * Name of the report in the messages, e.g. {@code Markdown}.
     */
    String name();

    /**
     * Values of {@code report_type} handled by this generator, the main one first, e.g. {@code markdown, md}.
     */
    List<String> types();

    /**
     * Path of the report file, from the path of the JSON report {@code jsonPath}: e.g. next to it with another extension,
     * see {@link ReportService#pathFor(Path, String)}.
     */
    Path path(Path jsonPath);

    /**
     * Why the report has nothing to write for this JSON analyze report, e.g. no value for {@code migration-spec.yaml}:
     * the tool then tells it to the agent and writes no file. Empty by default: the report can always be generated.
     */
    default Optional<String> whyNoContent(JsonNode report) {
        return Optional.empty();
    }

    /**
     * Returns the content of the report built from the JSON analyze report.
     *
     * @param existing the content of the report file when it already exists, {@code null} otherwise: a report which
     *        replaces the file ignores it
     */
    String generate(JsonNode report, String existing) throws IOException;
}
