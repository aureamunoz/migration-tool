///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 21+
//SOURCES ../api/McpClient.java

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Discovery: lists the tools of the MCP server with their parameters (name, type, required, default). Used to check
 * that the methods of {@code api/Quarkit.java} match the tools of the server, e.g. after a new tool or parameter.
 *
 * <pre>
 * jbang list-tools@snowdrop/quarkit
 * </pre>
 *
 * {@code list-tools} is an alias of the {@code jbang-catalog.json} at the root of the Quarkit project. In a clone:
 * {@code jbang mcp/skills/analyze/code/scripts/ListTools.java}.
 */
public class ListTools {

    public static void main(String[] args) {
        McpClient client = McpClient.fromEnv();
        try {
            for (JsonNode tool : client.listTools()) {
                JsonNode schema = tool.path("inputSchema");
                System.out.println(tool.path("name").asText());
                schema.path("properties").properties().forEach(p -> {
                    boolean required = false;
                    for (JsonNode r : schema.path("required")) {
                        required |= r.asText().equals(p.getKey());
                    }
                    JsonNode def = p.getValue().path("default");
                    System.out.printf("  %-14s %-8s%s%s%n", p.getKey(), p.getValue().path("type").asText(),
                            required ? " required" : "", def.isMissingNode() ? "" : " (default: " + def.asText() + ")");
                });
            }
        } catch (RuntimeException e) {
            System.err.println("error: " + e.getMessage());
            System.exit(1);
        }
    }
}
