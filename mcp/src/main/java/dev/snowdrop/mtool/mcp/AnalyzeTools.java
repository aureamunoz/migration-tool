package dev.snowdrop.mtool.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.snowdrop.mtool.mcp.plan.AnalyzePlan;
import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.MapTo;
import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.PlanQuery;
import dev.snowdrop.mtool.mcp.plan.OutputMapper;
import dev.snowdrop.mtool.mcp.plan.OutputMapper.Output;
import dev.snowdrop.mtool.mcp.plan.PlanLoader;
import dev.snowdrop.mtool.mcp.service.MarkdownReport;
import dev.snowdrop.mtool.mcp.service.MigrationSpecReport;
import dev.snowdrop.mtool.mcp.service.ReportGenerator;
import dev.snowdrop.mtool.mcp.service.ReportService;
import dev.snowdrop.mtool.mcp.service.YamlReport;
import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.ScannerType;
import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.parser.QueryUtils;
import dev.snowdrop.mtool.parser.QueryVisitor;
import dev.snowdrop.mtool.scanner.QueryScanner;
import dev.snowdrop.mtool.scanner.ScannerSpiRegistry;
import io.quarkiverse.mcp.server.TextContent;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolGuardrails;
import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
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
    /** The precondition is evaluated and false, e.g. the application is not Spring Boot. Read by the report generators. */
    public static final String STATUS_PRECONDITION_NOT_MET = "PRECONDITION_NOT_MET";
    /** The precondition cannot be evaluated: a clause is not supported by any scanner, or its scanner failed. */
    public static final String STATUS_PRECONDITION_ERROR = "PRECONDITION_ERROR";

    /** Scanner used when neither the plan nor the query defines one. */
    static final String DEFAULT_SCANNER = ScannerType.TREESITTER.label();

    /**
     * {@code true} when the argument {@code query} is the path of a plan file ({@code .yaml}, {@code .yml} or
     * {@code .json}) instead of queries separated by {@code ;}.
     */
    static boolean isPlanFile(String query) {
        return PlanLoader.isPlanFile(query);
    }

    /**
     * The queries to run: from a plan ({@code plan} is its name) or inline ({@code plan}, {@code scanner} and
     * {@code precondition} are null).
     */
    record QuerySet(String plan, String scanner, String precondition, List<ParsedQuery> queries) {
    }

    /**
     * A query of the user: the clauses to run on the scanners, or the reason why it is invalid.
     *
     * @param id id of the query in the report: the id of the plan query, or the query itself for an inline query
     * @param scanner scanner which must run the clauses, null to use the scanner of the plan (or the default one)
     */
    record ParsedQuery(String id, String text, String description, String scanner, List<Query> clauses, String error,
            List<MapTo> mapTo) {

        /** A query without {@code mapTo}, e.g. an inline query. */
        ParsedQuery(String id, String text, String description, String scanner, List<Query> clauses, String error) {
            this(id, text, description, scanner, clauses, error, List.of());
        }
    }

    /**
     * JSON analyze report: saved by the server, or returned as the only text content with {@code return_json=true}.
     * {@code plan} and {@code precondition} are only set when the queries come from a plan.
     */
    public record AnalyzeReport(String status, String summary, @JsonInclude(JsonInclude.Include.NON_NULL) String plan,
            String projectPath, String outputPath, int totalMatches, int invalidQueries,
            Map<String, Integer> matchesPerFileType,
            @JsonInclude(JsonInclude.Include.NON_NULL) PreconditionReport precondition,
            @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, Object> outputs,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> warnings, List<QueryReport> queries) {
    }

    /**
     * Result of the precondition of the plan: when it is not matched, the queries are not run.
     */
    public record PreconditionReport(String query, String scanner, boolean matched, int count, List<Result> matches,
            String error) {
    }

    /**
     * Matches (or error) of one query. {@code scanner} is the scanner(s) which ran the query, null when it is invalid.
     */
    public record QueryReport(String id, String query, @JsonInclude(JsonInclude.Include.NON_NULL) String description,
            String scanner, int count, List<Result> matches, String error) {
    }

    /**
     * Result of the scan of a project, shared by the analyze tools.
     */
    record Analysis(String projectPath, String plan, int queryCount, int totalMatches, int errors,
            List<QueryReport> queryReports, Map<String, Integer> matchesPerFileType, PreconditionReport precondition,
            Outputs outputs) {

        /** The precondition was evaluated and is not met: the project does not match it. */
        boolean preconditionNotMet() {
            return precondition != null && !precondition.matched() && precondition.error() == null;
        }

        /** The precondition cannot be evaluated: it is not known whether the project matches it. */
        boolean preconditionError() {
            return precondition != null && precondition.error() != null;
        }

        String summary() {
            StringBuilder summary = new StringBuilder();
            if (preconditionError()) {
                return summary.append("Precondition cannot be evaluated in project '").append(projectPath).append("': ")
                        .append(precondition.error()).append(". The ").append(queryCount)
                        .append(" query(ies) of the plan were not run: check the precondition of the plan: ")
                        .append(precondition.query())
                        .toString();
            }
            if (preconditionNotMet()) {
                return summary.append("Precondition not met in project '").append(projectPath).append("': ")
                        .append(precondition.query()).append(". The ").append(queryCount)
                        .append(" query(ies) of the plan were not run")
                        .toString();
            }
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
            String status = preconditionError() ? STATUS_PRECONDITION_ERROR
                    : preconditionNotMet() ? STATUS_PRECONDITION_NOT_MET
                            : totalMatches > 0 ? STATUS_FOUND : STATUS_NO_MATCHES;
            return new AnalyzeReport(status, summary(), plan, projectPath, outputPath, totalMatches, errors,
                    matchesPerFileType, precondition, outputs == null ? null : outputs.values(),
                    outputs == null ? null : outputs.warnings(), queryReports);
        }
    }

    /**
     * Values of the fields of migration-spec.yaml computed with the {@code mapTo} of the plan queries (F2 of #472), in
     * the order of the plan. {@code warnings} tells why a field has no value, prefixed by the id of the query.
     */
    record Outputs(Map<String, Object> values, List<String> warnings) {

        /** {@code null} when no query has a {@code mapTo}: the report then has no outputs. */
        static Outputs of(List<ParsedQuery> queries) {
            return queries.stream().anyMatch(q -> !q.mapTo().isEmpty())
                    ? new Outputs(new LinkedHashMap<>(), new ArrayList<>())
                    : null;
        }

        void add(ParsedQuery query, List<Result> matches) {
            for (MapTo mapTo : query.mapTo()) {
                Output output = OutputMapper.map(mapTo, matches);
                if (output.value() != null) {
                    values.put(output.to(), output.value());
                }
                if (output.warning() != null) {
                    warnings.add(query.id() + ": " + output.warning());
                }
            }
        }

        /** A query in error gives no value: the warning tells it, its error is in its query report. */
        void failed(ParsedQuery query) {
            for (MapTo mapTo : query.mapTo()) {
                warnings.add(query.id() + ": the query failed, no value for " + mapTo.to());
            }
        }

        /** The warnings, {@code null} when there is none: the report then has no warnings. */
        @Override
        public List<String> warnings() {
            return warnings.isEmpty() ? null : warnings;
        }
    }

    /**
     * Matches of the clauses of a query: {@code clauseCounts} has the number of matches of each clause, {@code error} is
     * set when a clause cannot be run (no scanner supporting it).
     */
    private record ClauseResults(List<Result> matches, List<Integer> clauseCounts, Set<String> scanners,
            Map<String, Integer> matchesPerFileType, String error) {

        String scanner() {
            return scanners.isEmpty() ? null : String.join(",", scanners);
        }
    }

    @Inject
    ObjectMapper objectMapper;

    @Inject
    ReportService reportService;

    /**
     * Directory of the plans which override the plans packaged in the JAR, e.g. a {@code spring-quarkus-planning.yml}
     * changed without rebuilding the server. Not set: the working directory, see
     * {@link PlanLoader#locate(String, Optional)}.
     */
    @ConfigProperty(name = "quarkit.plans-dir")
    Optional<Path> plansDir;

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
     *        ({@code <name>.yml}), {@code "migration-spec"} to write the {@code outputs} to {@code migration-spec.yaml}
     *        next to the JSON report: one type per call
     * @param returnJson {@code true} to return the JSON report to the agent instead of saving the reports
     * @return a {@link ToolResponse} containing one text content: the fields of the analysis, or the JSON report when
     *         {@code returnJson} is {@code true}. No structured content
     */
    @ToolGuardrails(input = FilesystemAccessGuardrail.class)
    @Tool(name = "quarkit_analyze", description = "Analyze the source to discover the java classes, annotations, properties, etc files. "
            + "Accepts multiple queries separated by semicolons, e.g. 'java class all;java annotation all', or the path of "
            + "a plan file (YAML or JSON) listing the queries, e.g. 'mcp/skills/analyze/plans/java-app-v2.yml': each query of the "
            + "report then has the 'id' of the plan query. When the precondition of the plan is not matched, the queries "
            + "are not run and the status is " + STATUS_PRECONDITION_NOT_MET + ". When the precondition cannot be "
            + "evaluated (e.g. a clause that no scanner supports), the queries are not run and the status is "
            + STATUS_PRECONDITION_ERROR + ". "
            + "By default, the server saves the JSON analyze report, including all the matches, to the file 'output_path' and "
            + "returns only a summary: the agent must not write the report. 'outputPath' of the response lists the files saved "
            + "by the server. With report_type 'markdown' (or 'md') or 'yaml' (or 'yml'), the server also saves the Markdown "
            + "report (<name>" + MarkdownReport.EXTENSION + ") or the YAML report (<name>" + YamlReport.EXTENSION
            + ") next to the file 'outputPath', e.g. quarkit-analyze.json -> quarkit-analyze"
            + MarkdownReport.EXTENSION + " or quarkit-analyze" + YamlReport.EXTENSION + ". "
            + "With report_type 'migration-spec' and a plan whose queries have a 'mapTo' (e.g. "
            + "'mcp/skills/analyze/plans/spring-quarkus-planning.yml'), the server writes the values of the 'outputs' to "
            + MigrationSpecReport.FILE_NAME + " next to the file 'outputPath': when this file exists, only these fields "
            + "change. "
            + "With return_json=true, the server saves no file: it returns only the JSON analyze report (with the matches) "
            + "as text, and the agent must write it to its 'outputPath'")
    public ToolResponse analyze(
            @ToolArg(name = "query", description = "Queries to perform, separated by ';'. Each query has 3 parts: <fileType> <symbol> <operation>. "
                    + "Example: 'java class all;java annotation all';pom dependency all; properties all. "
                    + "Or the path of a plan file (ending with .yaml, .yml or .json, relative to the working directory of the "
                    + "server or absolute), or the name of a plan packaged with the server ('spring-quarkus-planning.yml', "
                    + "'java-app-v2.yml', overridden by a file of this name in the directory quarkit.plans-dir, or in the working directory of the server when quarkit.plans-dir is not set), with: 'name', optional 'scanner' (preferred scanner of the plan: "
                    + "treesitter, maven, openrewrite, file-search or application), optional 'precondition' and 'queries'. Each query "
                    + "has a mandatory 'id' (kebab-case, unique) and 'query' (written with the query language, e.g. "
                    + "'find all java.class' or \"pom.dependency is (gavs='org.springframework.boot:spring-boot-starter-parent:3.5.3')\"), "
                    + "an optional 'description' and an optional 'scanner' (the query is invalid when this scanner does "
                    + "not support it)") String userQueries,
            @ToolArg(name = "project_path", description = "Project path", defaultValue = ".") String projectPath,
            @ToolArg(name = "output_path", description = "Path of the JSON analyze report file, saved by the server (or by the "
                    + "agent with return_json=true). Default: <project_path>/"
                    + DEFAULT_OUTPUT_PATH, required = false) String outputPath,
            @ToolArg(name = "report_type", description = "Type of the report saved by the server (one type per call): '"
                    + ReportService.JSON
                    + "' (the JSON file only), 'markdown' or 'md' (the JSON file and the Markdown report <name>"
                    + MarkdownReport.EXTENSION + "), 'yaml' or 'yml' (the JSON file and the YAML report <name>"
                    + YamlReport.EXTENSION + "), 'migration-spec' (the JSON file and the values of the 'outputs' in "
                    + MigrationSpecReport.FILE_NAME + " next to it). Must be '" + ReportService.JSON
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

        QuerySet queries;
        try {
            queries = parseQueries(userQueries, plansDir);
        } catch (IOException | IllegalArgumentException e) {
            LOG.errorf("Failed to read the plan file %s: %s", userQueries, e.getMessage());
            return ToolResponse.error(e.getMessage());
        }
        Analysis analysis = scan(queries, projectPath);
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

        // The other report (Markdown, YAML or migration-spec.yaml) is saved next to the JSON file
        List<String> outputFiles = new ArrayList<>(List.of(outputFile.toString()));
        if (generator.isPresent()) {
            ReportGenerator g = generator.get();
            JsonNode reportJson = objectMapper.valueToTree(report);
            Optional<String> noContent = g.whyNoContent(reportJson);
            if (noContent.isPresent()) {
                // Not a failure (e.g. the application is not Spring Boot): the agent must tell the user why
                Path target = g.path(outputFile);
                LOG.infof("Nothing written to %s: %s", target, noContent.get());
                return ToolResponse.error("Nothing written to '" + target + "': " + noContent.get()
                        + ". The JSON analyze report has been saved to the file: " + outputFile);
            }
            Path reportFile;
            try {
                reportFile = reportService.write(g, reportJson, outputFile);
            } catch (IOException | RuntimeException e) {
                Path target = g.path(outputFile);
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
        StringBuilder fields = new StringBuilder().append("status: ").append(report.status());
        if (report.plan() != null) {
            fields.append("\nplan: ").append(report.plan());
        }
        if (report.precondition() != null) {
            fields.append("\nprecondition: ").append(report.precondition().query())
                    .append(report.precondition().matched() ? " (matched)"
                            : report.precondition().error() != null ? " (error)" : " (not met)");
        }
        return fields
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
     * The queries of the user: the path of a plan file ({@link #isPlanFile(String)}), or queries separated by {@code ;}.
     *
     * @throws IOException when the plan file cannot be read
     * @throws IllegalArgumentException when the plan file does not exist or is not valid, see {@link PlanLoader}
     */
    static QuerySet parseQueries(String userQueries, Optional<Path> plansDir) throws IOException {
        if (isPlanFile(userQueries)) {
            PlanLoader.Source source = PlanLoader.locate(userQueries, plansDir);
            AnalyzePlan plan = PlanLoader.load(source);
            LOG.infof("Plan '%s' read from %s: %d query(ies)", plan.name(), source, plan.queries().size());
            List<ParsedQuery> queries = plan.queries().stream().map(AnalyzeTools::parsePlanQuery).toList();
            String name = plan.name() == null || plan.name().isBlank() ? source.fileName() : plan.name();
            return new QuerySet(name, plan.scanner(),
                    plan.precondition() == null ? null : plan.precondition().trim(), queries);
        }
        List<ParsedQuery> queries = new ArrayList<>();
        for (String queryStr : userQueries.split(";")) {
            queries.add(parseInlineQuery(queryStr.trim()));
        }
        return new QuerySet(null, null, null, queries);
    }

    /**
     * Inline query: {@code <fileType> [<symbol>] <operation>}, e.g. {@code java class all}. Its id is the query itself.
     */
    private static ParsedQuery parseInlineQuery(String query) {
        String[] param = query.split(" ");
        if (param.length < 2) {
            return new ParsedQuery(query, query, null, null, List.of(),
                    "query must have at least 2 parts: <fileType> [<symbol>] <operation>");
        }
        Query q = param.length == 2
                ? new Query(param[0], "", param[1], Collections.emptyMap())
                : new Query(param[0], param[1], param[2], Collections.emptyMap());
        return new ParsedQuery(query, query, null, null, List.of(q), null);
    }

    /**
     * Query of a plan, written with the query language. The clauses of a query combined with OR or AND are all run:
     * their matches are aggregated (inventory of the project, no rule to match). A query with a syntax error is
     * invalid: the parser must not ignore a part of it (e.g. the text after a lowercase {@code and}).
     */
    private static ParsedQuery parsePlanQuery(PlanQuery planQuery) {
        String text = planQuery.query().trim();
        List<Query> clauses;
        try {
            clauses = clauses(QueryUtils.parseStrict(text).visitor());
        } catch (IllegalArgumentException e) {
            LOG.debugf("Invalid query '%s' of the plan: %s", planQuery.id(), e.getMessage());
            clauses = List.of();
        }
        return clauses.isEmpty()
                ? new ParsedQuery(planQuery.id(), text, planQuery.description(), planQuery.scanner(), List.of(),
                        "query cannot be parsed with the query language, e.g. 'find all java.class'", planQuery.mapTo())
                : new ParsedQuery(planQuery.id(), text, planQuery.description(), planQuery.scanner(), clauses, null,
                        planQuery.mapTo());
    }

    private static List<Query> clauses(QueryVisitor visitor) {
        Set<Query> clauses = new LinkedHashSet<>(visitor.getSimpleQueries());
        clauses.addAll(visitor.getOrQueries());
        clauses.addAll(visitor.getAndQueries());
        return List.copyOf(clauses);
    }

    /**
     * Scan a Java project using queries against the target project path.
     * <p>
     * Runs the precondition of the plan first, if any: when it is not matched, the queries are not run. Then runs each
     * query with its scanner (see {@link #run}), and aggregates query results, match counts per file type and the
     * invalid queries into an {@link Analysis} object.
     *
     * @param queries the queries to execute, see {@link #parseQueries(String)}
     * @param projectPath path to the project directory to be scanned
     * @return an {@link Analysis} result containing matched records, counts, file type breakdowns, and query reports
     */
    private Analysis scan(QuerySet queries, String projectPath) {
        String planScanner = queries.scanner() == null ? DEFAULT_SCANNER : queries.scanner();
        Config cfg = new Config(projectPath, null, null, null, false, null, planScanner, null);
        ScannerSpiRegistry registry = new ScannerSpiRegistry();

        PreconditionReport precondition = null;
        if (queries.precondition() != null) {
            precondition = precondition(cfg, registry, queries.precondition());
            if (!precondition.matched()) {
                if (precondition.error() != null) {
                    LOG.warnf("Precondition cannot be evaluated for the project %s: %s (%s)", projectPath,
                            queries.precondition(), precondition.error());
                } else {
                    LOG.infof("Precondition not met for the project %s: %s", projectPath, queries.precondition());
                }
                // The queries are not run: no value of migration-spec.yaml
                return new Analysis(projectPath, queries.plan(), queries.queries().size(), 0, 0, List.of(),
                        Map.of(), precondition, null);
            }
        }

        List<QueryReport> queryReports = new ArrayList<>();
        Map<String, Integer> matchesPerFileType = new LinkedHashMap<>();
        Outputs outputs = Outputs.of(queries.queries());
        int totalMatches = 0;
        int errors = 0;

        for (ParsedQuery query : queries.queries()) {
            if (query.error() != null) {
                queryReports.add(new QueryReport(query.id(), query.text(), query.description(), null, 0, List.of(),
                        query.error()));
                errors++;
                if (outputs != null) {
                    outputs.failed(query);
                }
                continue;
            }
            LOG.infof("Scan the project: %s using query: %s", projectPath, query.text());

            ClauseResults results = run(cfg, registry, query.clauses(), query.scanner());
            if (results.error() != null) {
                queryReports.add(new QueryReport(query.id(), query.text(), query.description(), results.scanner(), 0,
                        List.of(), results.error()));
                errors++;
                if (outputs != null) {
                    outputs.failed(query);
                }
                continue;
            }
            totalMatches += results.matches().size();
            results.matchesPerFileType().forEach((type, count) -> matchesPerFileType.merge(type, count, Integer::sum));
            queryReports.add(new QueryReport(query.id(), query.text(), query.description(), results.scanner(),
                    results.matches().size(), results.matches(), null));
            if (outputs != null) {
                outputs.add(query, results.matches());
            }
        }
        return new Analysis(projectPath, queries.plan(), queries.queries().size(), totalMatches, errors, queryReports,
                matchesPerFileType, precondition, outputs);
    }

    /**
     * Runs the precondition: each clause is matched when it has matches, and the clauses are combined with AND and OR
     * as written ({@code A AND B OR C} is {@code (A AND B) OR C}).
     */
    private PreconditionReport precondition(Config cfg, ScannerSpiRegistry registry, String query) {
        QueryUtils.StrictQuery parsed;
        try {
            // The plan loader has already checked the syntax of the precondition
            parsed = QueryUtils.parseStrict(query);
        } catch (IllegalArgumentException e) {
            return new PreconditionReport(query, null, false, 0, List.of(), e.getMessage());
        }
        List<Query> clauses = clauses(parsed.visitor());
        ClauseResults results = run(cfg, registry, clauses, null);
        if (results.error() != null) {
            return new PreconditionReport(query, results.scanner(), false, 0, List.of(), results.error());
        }
        Map<Query, Integer> counts = new HashMap<>();
        for (int i = 0; i < clauses.size(); i++) {
            counts.put(clauses.get(i), results.clauseCounts().get(i));
        }
        boolean matched = parsed.expression().evaluate(q -> counts.getOrDefault(q, 0) > 0);
        return new PreconditionReport(query, results.scanner(), matched, results.matches().size(), results.matches(),
                null);
    }

    /**
     * Runs the clauses of a query.
     * <p>
     * The scanner of a clause is {@code scanner} when it is set (scanner of the plan query): the query is invalid when
     * this scanner does not support the clause, no other scanner is used. Otherwise, the scanner of the plan (or the
     * default one, {@code config.scanner()}) when it supports the clause, else another scanner supporting it.
     */
    private static ClauseResults run(Config cfg, ScannerSpiRegistry registry, List<Query> clauses, String scanner) {
        List<Result> matches = new ArrayList<>();
        List<Integer> clauseCounts = new ArrayList<>();
        Set<String> scanners = new LinkedHashSet<>();
        Map<String, Integer> matchesPerFileType = new LinkedHashMap<>();

        for (Query q : clauses) {
            QueryScanner queryScanner;
            if (scanner != null) {
                Optional<QueryScanner> s = registry.findScanner(scanner);
                if (s.isEmpty() || !s.get().supports(q)) {
                    return new ClauseResults(List.of(), List.of(), Set.of(), Map.of(),
                            "the scanner '" + scanner + "' does not support the clause " + describe(q));
                }
                queryScanner = s.get();
            } else {
                try {
                    queryScanner = registry.resolveScannerForQuery(cfg, q);
                } catch (IllegalArgumentException e) {
                    return new ClauseResults(List.of(), List.of(), Set.of(), Map.of(), e.getMessage());
                }
                // The registry falls back to the openrewrite scanner, even when it does not support the clause: report
                // the clause as not supported instead of "no match"
                if (!queryScanner.supports(q)) {
                    return new ClauseResults(List.of(), List.of(), Set.of(), Map.of(),
                            "no scanner supports the clause " + describe(q));
                }
            }
            List<Result> partial;
            try {
                partial = queryScanner.scansCodeFor(cfg, q);
            } catch (RuntimeException e) {
                // The other queries are still run: only this query is invalid
                LOG.errorf(e, "The scanner %s failed for %s", queryScanner.getScannerType(), describe(q));
                return new ClauseResults(List.of(), List.of(), Set.of(queryScanner.getScannerType()), Map.of(),
                        "the scanner '" + queryScanner.getScannerType() + "' failed for the clause " + describe(q)
                                + ": " + e.getMessage());
            }
            LOG.infof("Scanner %s found %d matches for %s", queryScanner.getScannerType(), partial.size(), describe(q));
            scanners.add(queryScanner.getScannerType());
            matches.addAll(partial);
            clauseCounts.add(partial.size());
            matchesPerFileType.merge(q.fileType(), partial.size(), Integer::sum);
        }
        return new ClauseResults(matches, clauseCounts, scanners, matchesPerFileType, null);
    }

    private static String describe(Query q) {
        return q.fileType() + (q.symbol().isEmpty() ? "" : "." + q.symbol())
                + (q.operation().isEmpty() ? "" : " (" + q.operation() + ")")
                + (q.keyValues().isEmpty() ? "" : " " + q.keyValues());
    }
}
