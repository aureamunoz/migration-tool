///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 21+
//SOURCES ../api/McpClient.java
//SOURCES ../api/Quarkit.java

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Scenario 1bis of the analyze skill: analyzes an application with the Quarkit MCP server, called by this script (no
 * MCP connection of the agent). The server runs the queries of the plan and saves the reports: the script prints only
 * the fields the agent needs, never the matches.
 *
 * <pre>
 * jbang analyze-app@snowdrop/quarkit --project /path/to/app --plan /path/to/plan.yml \
 *       [--output /path/to/quarkit-analyze.json] [--type json|md|yml]
 * </pre>
 *
 * {@code analyze-app} is an alias of the {@code jbang-catalog.json} at the root of the Quarkit project: the script runs
 * from any directory, e.g. the project of the user. In a clone: {@code jbang mcp/skills/analyze/code/scripts/AnalyzeApp.java}.
 *
 * Output (exit code 0), one {@code <field>: <value>} per line:
 *
 * <pre>
 * status: FOUND
 * summary: Found 89 match(es) in project '/path/to/app' across 9 query(ies)
 * outputPath: /path/to/quarkit-analyze.json, /path/to/quarkit-analyze.md
 * </pre>
 *
 * An error (server not reachable, Access denied, invalid plan, ...): {@code error: <message>} on stderr, exit code 1.
 * The server: {@code QUARKIT_MCP_URL}, default {@code http://localhost:8080/mcp}.
 */
public class AnalyzeApp {

    private static final String QUERIES = "java class all;java annotation all;java interface all;pom dependency all;properties all";

    public static void main(String[] args) {
        Map<String, String> options = options(args);
        String project = options.get("project");
        if (project == null) {
            System.err.println("usage: AnalyzeApp --project <path> [--plan <plan.yml>] [--output <report.json>] [--type json|md|yml]");
            System.exit(2);
        }
        try {
            Quarkit.Analysis analysis = Quarkit.fromEnv().analyze(project,
                    options.getOrDefault("plan", QUERIES), options.get("output"), options.get("type"));
            for (String field : new String[] { "status", "precondition", "summary", "outputPath" }) {
                if (analysis.field(field) != null) {
                    System.out.println(field + ": " + analysis.field(field));
                }
            }
        } catch (RuntimeException e) {
            System.err.println("error: " + e.getMessage());
            System.exit(1);
        }
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        for (int i = 0; i < args.length - 1; i += 2) {
            if (!args[i].startsWith("--")) {
                System.err.println("Unexpected argument: " + args[i]);
                System.exit(2);
            }
            options.put(args[i].substring(2), args[i + 1]);
        }
        return options;
    }
}
