package dev.snowdrop.mtool.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.snowdrop.mtool.mcp.service.MarkdownReport;
import dev.snowdrop.mtool.mcp.service.ReportGenerator;
import dev.snowdrop.mtool.mcp.service.ReportService;
import dev.snowdrop.mtool.mcp.service.YamlReport;
import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.scanner.ScanCommandExecutor;
import io.quarkiverse.mcp.server.TextContent;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolGuardrails;
import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

/**
 * MCP Tools for analyzing project source code and configuration.
 * <p>
 * Provides tools to discover Java classes, interfaces, annotations, configuration properties, Maven dependencies, and
 * other AST nodes using pluggable scanners (e.g. tree-sitter). Results can be serialized to a JSON report file
 * and optionally converted to Markdown or Yaml.
 */
public class AnalyzeTools {

    private static final Logger LOG = Logger.getLogger(AnalyzeTools.class);

    static final String DEFAULT_OUTPUT_PATH = "quarkit-analyze.json";

    static final String STATUS_FOUND = "FOUND";
    static final String STATUS_NO_MATCHES = "NO_MATCHES";

    /**
     * JSON analyze report: saved by the server, or returned as the only text content with {@code return_json=true}.
     */
    public record AnalyzeReport(String status, String summary, String projectPath, String outputPath, int totalMatches,
            int invalidQueries, Map<String, Integer> matchesPerFileType, List<QueryReport> queries) {
    }

    /**
     * Matches (or error) of one query.
     */
    public record QueryReport(String query, int count, List<Result> matches, String error) {
    }

    /**
     * Result of the scan of a project, shared by the analyze tools.
     */
    record Analysis(String projectPath, int queryCount, int totalMatches, int errors,
            List<QueryReport> queryReports, Map<String, Integer> matchesPerFileType) {

        String summary() {
            StringBuilder summary = new StringBuilder();
            if (totalMatches == 0) {
                summary.append("No matches found in project '").append(projectPath).append("' for ")
                        .append(queryCount).append(" query(ies)");
            } else {
                summary.append("Found ").append(totalMatches).append(" match(es) in project '").append(projectPath)
                        .append("' across ").append(queryCount).append(" query(ies)");
            }
            if (errors > 0) {
                summary.append(", ").append(errors).append(" invalid query(ies)");
            }
            return summary.toString();
        }

        AnalyzeReport report(String outputPath) {
            return new AnalyzeReport(totalMatches > 0 ? STATUS_FOUND : STATUS_NO_MATCHES, summary(), projectPath,
                    outputPath, totalMatches, errors, matchesPerFileType, queryReports);
        }
    }

    @Inject
    ObjectMapper objectMapper;

    @Inject
    ReportService reportService;

    /**
     * Analyzes project source code: by default, the server saves the reports, otherwise it returns the JSON report.
     * <p>
     * Scans the target project using the provided queries, then:
     * <ul>
     * <li>{@code returnJson = false} (default): writes the detailed {@link AnalyzeReport} to {@code outputPath}, and
     * generates next to it, via {@link ReportService}, the Markdown report ({@code reportType} {@code "markdown"} or
     * {@code "md"}) or the YAML report ({@code "yaml"} or {@code "yml"}). Returns only the fields of the analysis as
     * text (status, summary, projectPath, outputPath, totalMatches, invalidQueries, matchesPerFileType), without the
     * matches.</li>
     * <li>{@code returnJson = true}: writes no file and returns only the full {@link AnalyzeReport} (with the matches), as
     * the only text content (no structured content), which the agent must write to {@code outputPath}.
     * {@code reportType} must then be {@code "json"}.</li>
     * </ul>
     *
     * @param userQueries semicolon-separated scanner queries in the format {@code <fileType> [<symbol>] <operation>}
     *        (e.g. {@code "java class all;java annotation all;properties all"})
     * @param projectPath root directory of the project to scan (defaults to {@code "."})
     * @param outputPath path of the JSON analyze report (defaults to {@code <project_path>/quarkit-analyze.json})
     * @param reportType {@code "json"} (default) for the JSON report only, {@code "markdown"} / {@code "md"} or
     *        {@code "yaml"} / {@code "yml"} to also generate the Markdown report ({@code <name>.md}) or the YAML report
     *        ({@code <name>.yml}): one type per call
     * @param returnJson {@code true} to return the JSON report to the agent instead of saving the reports
     * @return a {@link ToolResponse} containing one text content: the fields of the analysis, or the JSON report when
     *         {@code returnJson} is {@code true}. No structured content
     */
    @ToolGuardrails(input = FilesystemAccessGuardrail.class)
    @Tool(name = "quarkit_analyze", description = "Analyze the source to discover the java classes, annotations, properties, etc files. "
            + "Accepts multiple queries separated by semicolons, e.g. 'java class all;java annotation all'. "
            + "By default, the server saves the JSON analyze report, including all the matches, to the file 'output_path' and "
            + "returns only a summary: the agent must not write the report. 'outputPath' of the response lists the files saved "
            + "by the server. With report_type 'markdown' (or 'md') or 'yaml' (or 'yml'), the server also saves the Markdown "
            + "report (<name>" + MarkdownReport.EXTENSION + ") or the YAML report (<name>" + YamlReport.EXTENSION
            + ") next to the file 'outputPath', e.g. quarkit-analyze.json -> quarkit-analyze"
            + MarkdownReport.EXTENSION + " or quarkit-analyze" + YamlReport.EXTENSION + ". "
            + "With return_json=true, the server saves no file: it returns only the JSON analyze report (with the matches) "
            + "as text, and the agent must write it to its 'outputPath'")
    public ToolResponse analyze(
            @ToolArg(name = "query", description = "Queries to perform, separated by ';'. Each query has 3 parts: <fileType> <symbol> <operation>. "
                    + "Example: 'java class all;java annotation all';pom dependency all; properties all") String userQueries,
            @ToolArg(name = "project_path", description = "Project path", defaultValue = ".") String projectPath,
            @ToolArg(name = "output_path", description = "Path of the JSON analyze report file, saved by the server (or by the "
                    + "agent with return_json=true). Default: <project_path>/"
                    + DEFAULT_OUTPUT_PATH, required = false) String outputPath,
            @ToolArg(name = "report_type", description = "Type of the report saved by the server (one type per call): '"
                    + ReportService.JSON
                    + "' (the JSON file only), 'markdown' or 'md' (the JSON file and the Markdown report <name>"
                    + MarkdownReport.EXTENSION + "), 'yaml' or 'yml' (the JSON file and the YAML report <name>"
                    + YamlReport.EXTENSION + "). Must be '" + ReportService.JSON
                    + "' with return_json=true", defaultValue = ReportService.JSON) String reportType,
            @ToolArg(name = "return_json", description = "true to return the JSON analyze report to the agent, which must "
                    + "write it to 'outputPath': the server then saves no file. Default: false, the server saves the reports", defaultValue = "false") boolean returnJson) {

        // One report type per call. No generator for json: the JSON report is always written below (by the server or
        // by the agent with return_json)
        boolean json = reportType == null || reportType.isBlank() || ReportService.JSON.equalsIgnoreCase(reportType.trim());
        Optional<ReportGenerator> generator = json ? Optional.empty() : reportService.generator(reportType);
        if (!json && generator.isEmpty()) {
            return ToolResponse.error("Invalid report_type '" + reportType + "': use one of " + reportService.types());
        }
        if (returnJson && !json) {
            return ToolResponse.error("Invalid report_type '" + reportType + "' with return_json=true: the server saves no "
                    + "file, use report_type '" + ReportService.JSON + "'");
        }

        Path outputFile = ((outputPath == null || outputPath.isBlank())
                ? Paths.get(projectPath, DEFAULT_OUTPUT_PATH)
                : Paths.get(outputPath)).toAbsolutePath().normalize();

        Analysis analysis = scan(userQueries, projectPath);
        AnalyzeReport report = analysis.report(outputFile.toString());

        if (returnJson) {
            return jsonResponse(report);
        }

        try {
            if (outputFile.getParent() != null) {
                Files.createDirectories(outputFile.getParent());
            }
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(outputFile.toFile(), report);
        } catch (IOException e) {
            LOG.errorf(e, "Failed to write the analyze report to: %s", outputFile);
            return ToolResponse.error("Failed to write the analyze report to '" + outputFile + "': " + e.getMessage());
        }
        LOG.infof("Analyze report saved to: %s", outputFile);

        // The other report (Markdown or YAML) is saved next to the JSON file
        List<String> outputFiles = new ArrayList<>(List.of(outputFile.toString()));
        if (generator.isPresent()) {
            ReportGenerator g = generator.get();
            Path reportFile;
            try {
                reportFile = reportService.write(g, objectMapper.valueToTree(report), outputFile);
            } catch (IOException | RuntimeException e) {
                Path target = ReportService.pathFor(outputFile, g.extension());
                LOG.errorf(e, "Failed to write the %s report to: %s", g.name(), target);
                // The JSON report is already saved: tell it, otherwise the user thinks that nothing was saved
                return ToolResponse.error("Failed to write the " + g.name() + " report to '" + target + "': "
                        + e.getMessage() + ". The JSON analyze report has been saved to the file: " + outputFile);
            }
            LOG.infof("%s report saved to: %s", g.name(), reportFile);
            outputFiles.add(reportFile.toString());
        }

        // Only the fields of the analysis, as text: the matches are in the saved files
        return new ToolResponse(
                false,
                List.of(new TextContent(fields(report, String.join(", ", outputFiles)).toString())),
                null,
                Map.of());
    }

    /**
     * Response with {@code return_json=true}: no file is saved, the full JSON report is the only text content. Its fields
     * (status, summary, outputPath, ...) are the summary of the analysis: no separate summary.
     */
    private ToolResponse jsonResponse(AnalyzeReport report) {
        String reportJson;
        try {
            reportJson = objectMapper.writeValueAsString(report);
        } catch (JsonProcessingException e) {
            LOG.errorf(e, "Failed to serialize the analyze report");
            return ToolResponse.error("Failed to serialize the analyze report: " + e.getMessage());
        }

        // Only the JSON report, as text (no structured content): all the MCP clients pass the text contents to the model
        // when there is no structured content (e.g. Claude Code, IBM Bob)
        return new ToolResponse(
                false,
                List.of(new TextContent(reportJson)),
                null,
                Map.of());
    }

    /**
     * The fields of the analysis, as {@code <field>: <value>} lines: the response read by the agent when the server saves
     * the reports. {@code outputPath} lists the files saved by the server (the JSON file first).
     */
    private static StringBuilder fields(AnalyzeReport report, String outputPath) {
        return new StringBuilder()
                .append("status: ").append(report.status())
                .append("\nsummary: ").append(report.summary())
                .append("\nprojectPath: ").append(report.projectPath())
                .append("\noutputPath: ").append(outputPath)
                .append("\ntotalMatches: ").append(report.totalMatches())
                .append("\ninvalidQueries: ").append(report.invalidQueries())
                .append("\nmatchesPerFileType: ").append(report.matchesPerFileType().isEmpty() ? "none"
                        : report.matchesPerFileType().entrySet().stream()
                                .map(e -> e.getKey() + "=" + e.getValue())
                                .collect(Collectors.joining(", ")));
    }

    /**
     * Scan a Java project using queries against the target project path.
     * <p>
     * Parses each query string into its components ({@code <fileType> [<symbol>] <operation>}), runs the
     * {@link ScanCommandExecutor} using the associated scanner (TreeSitter, JavaParser), and aggregates query results, match
     * counts per file type and any query syntax errors into an {@link Analysis} object.
     *
     * @param userQueries semicolon-separated list of queries to execute (e.g. {@code "java class all;java annotation all"})
     * @param projectPath path to the project directory to be scanned
     * @return an {@link Analysis} result containing matched records, counts, file type breakdowns, and query reports
     */
    private Analysis scan(String userQueries, String projectPath) {
        Config cfg = new Config(projectPath, null, null, null, false, null, "treesitter", null);
        ScanCommandExecutor executor = new ScanCommandExecutor();

        String[] queryStrings = userQueries.split(";");
        List<QueryReport> queryReports = new ArrayList<>();
        Map<String, Integer> matchesPerFileType = new LinkedHashMap<>();
        int totalMatches = 0;
        int errors = 0;

        for (String queryStr : queryStrings) {
            String trimmed = queryStr.trim();
            String[] param = trimmed.split(" ");
            if (param.length < 2) {
                String error = "query must have at least 2 parts: <fileType> [<symbol>] <operation>";
                queryReports.add(new QueryReport(trimmed, 0, List.of(), error));
                errors++;
                continue;
            }

            Query q;
            if (param.length == 2) {
                q = new Query(param[0], "", param[1], Collections.emptyMap());
            } else {
                q = new Query(param[0], param[1], param[2], Collections.emptyMap());
            }
            LOG.infof("Scan the project: %s using query: %s", projectPath, trimmed);

            List<Result> matches = executor.executeCommandForQuery(cfg, q);
            totalMatches += matches.size();
            matchesPerFileType.merge(q.fileType(), matches.size(), Integer::sum);
            queryReports.add(new QueryReport(trimmed, matches.size(), matches, null));
        }
        return new Analysis(projectPath, queryStrings.length, totalMatches, errors, queryReports,
                matchesPerFileType);
    }
}
