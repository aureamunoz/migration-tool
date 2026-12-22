//SOURCES McpClient.java

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The tools of the Quarkit MCP server as Java methods (code API): one method per tool, with the parameters of its
 * {@code inputSchema} (checked with the script {@code ListTools.java}). A script calls these methods instead of the
 * agent calling the MCP tools: the results stay in the script, which prints only what the agent needs.
 *
 * <pre>
 * Quarkit quarkit = Quarkit.fromEnv();
 * Quarkit.Analysis analysis = quarkit.analyze("/path/to/app", "/path/to/plan.yml", null, "md");
 * System.out.println(analysis.status() + " " + analysis.summary());
 * </pre>
 */
public final class Quarkit {

    private final McpClient client;

    public Quarkit(McpClient client) {
        this.client = client;
    }

    /**
     * The server {@code QUARKIT_MCP_URL}, default {@code http://localhost:8080/mcp}.
     */
    public static Quarkit fromEnv() {
        return new Quarkit(McpClient.fromEnv());
    }

    public McpClient client() {
        return client;
    }

    /**
     * The result of {@code quarkit_analyze}: the fields of its summary ({@code <field>: <value>} lines). The server has
     * saved the reports, listed by {@link #outputPaths()}: {@link #report()} reads the JSON report, in the script.
     */
    public record Analysis(Map<String, String> fields, String text) {

        public String field(String name) {
            return fields.get(name);
        }

        /**
         * FOUND, NO_MATCHES, PRECONDITION_NOT_MET (the precondition is not met) or PRECONDITION_ERROR (it cannot be
         * evaluated).
         */
        public String status() {
            return field("status");
        }

        public String summary() {
            return field("summary");
        }

        /**
         * The files saved by the server: the JSON report first, then the report of report_type (.md, .yml).
         */
        public List<String> outputPaths() {
            String paths = field("outputPath");
            return paths == null || paths.isBlank() ? List.of() : Arrays.stream(paths.split(",\\s*")).toList();
        }

        /**
         * The JSON report saved by the server, with all the matches: read in the script, not by the agent.
         */
        public JsonNode report() {
            if (outputPaths().isEmpty()) {
                throw new IllegalStateException("No report saved: " + text);
            }
            try {
                return McpClient.JSON.readTree(Files.readString(Path.of(outputPaths().get(0))));
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read the report " + outputPaths().get(0) + ": " + e.getMessage(), e);
            }
        }
    }

    /**
     * An error reported by a tool (e.g. Access denied, invalid plan): the message of the server.
     */
    public static final class ToolException extends RuntimeException {
        public ToolException(String tool, String message) {
            super(tool + ": " + message);
        }
    }

    /**
     * Tool {@code quarkit_analyze}: analyzes the application with queries ({@code java class all;pom dependency all})
     * or a plan file, and saves the reports.
     *
     * @param projectPath the application (under QUARKIT_ALLOWED_DIRS of the server)
     * @param query the queries separated by ';', or the path of a plan file (.yml, .yaml, .json)
     * @param outputPath the JSON report saved by the server, null for {@code <projectPath>/quarkit-analyze.json}
     * @param reportType json (null), markdown/md or yaml/yml: the other report saved next to the JSON file
     */
    public Analysis analyze(String projectPath, String query, String outputPath, String reportType) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("project_path", projectPath);
        args.put("query", query);
        args.put("output_path", outputPath);
        args.put("report_type", reportType);
        String text = call("quarkit_analyze", args);
        Map<String, String> fields = new LinkedHashMap<>();
        for (String line : text.split("\n")) {
            int colon = line.indexOf(": ");
            if (colon > 0) {
                fields.put(line.substring(0, colon).trim(), line.substring(colon + 2).trim());
            }
        }
        return new Analysis(fields, text);
    }

    /**
     * Tool {@code quarkit_references_list}: the reference maps (annotation, config, dependency) and their sections.
     */
    public String referencesList() {
        return call("quarkit_references_list", Map.of());
    }

    /**
     * Tool {@code quarkit_reference_lookup}: how a Spring annotation, property or dependency maps to Quarkus.
     *
     * @param map annotation, config or dependency
     * @param section a section of the map, or null
     * @param key e.g. "@Primary", or null for the whole section
     * @param mode full (null) or compat
     */
    public String referenceLookup(String map, String section, String key, String mode) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("map", map);
        args.put("section", section);
        args.put("key", key);
        args.put("mode", mode);
        return call("quarkit_reference_lookup", args);
    }

    /**
     * Tool {@code quarkit_validate}: validates a Spring to Quarkus migration.
     *
     * @param target the migrated Quarkus project
     * @param source the original Spring project
     * @param validator project-setup, persistence or all (null)
     * @param skipCompile true to skip the mvn compile check
     * @param parser treesitter (null) or javaparser
     */
    public String validate(String target, String source, String validator, boolean skipCompile, String parser) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("target", target);
        args.put("source", source);
        args.put("validator", validator);
        args.put("skipCompile", String.valueOf(skipCompile));
        args.put("parser", parser);
        return call("quarkit_validate", args);
    }

    private String call(String tool, Map<String, ?> args) {
        McpClient.ToolResult result = client.callTool(tool, args);
        if (result.isError()) {
            throw new ToolException(tool, result.text());
        }
        return result.text();
    }
}
