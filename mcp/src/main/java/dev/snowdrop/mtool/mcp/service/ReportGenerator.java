package dev.snowdrop.mtool.mcp.service;

import java.io.IOException;
import java.util.List;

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
     * Extension of the report file, with the dot, e.g. {@code .md}.
     */
    String extension();

    /**
     * Returns the content of the report built from the JSON analyze report.
     */
    String generate(JsonNode report) throws IOException;
}
