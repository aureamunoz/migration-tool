//DEPS com.fasterxml.jackson.core:jackson-databind:2.23.0

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The bridge between a script and an MCP server: calls its tools over Streamable HTTP, without an MCP connection of
 * the agent (MCP "code execution" pattern: the agent runs code which calls the tools, the intermediate results stay in
 * the script).
 * <p>
 * Protocol version 2026-07-28: no initialize handshake, each request carries its {@code _meta} (protocol version,
 * client info), so one POST is a complete call. The response is JSON or a {@code text/event-stream}: the JSON-RPC
 * response is then the {@code data:} of the event with the id of the request.
 * <p>
 * The URL of the server: {@code QUARKIT_MCP_URL}, default {@code http://localhost:8080/mcp}.
 */
public final class McpClient {

    public static final String PROTOCOL_VERSION = "2026-07-28";
    public static final String DEFAULT_URL = "http://localhost:8080/mcp";

    /**
     * The result of a tool: its text content and whether the tool reported an error.
     */
    public record ToolResult(String text, boolean isError, JsonNode raw) {
    }

    /**
     * An error of the call itself: the server cannot be reached, HTTP error, JSON-RPC error.
     */
    public static final class McpException extends RuntimeException {
        public McpException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    static final ObjectMapper JSON = new ObjectMapper();

    private final URI url;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final AtomicLong ids = new AtomicLong();

    public McpClient(String url) {
        this.url = URI.create(url);
    }

    /**
     * A client of the server {@code QUARKIT_MCP_URL}, default {@value #DEFAULT_URL}.
     */
    public static McpClient fromEnv() {
        String url = System.getenv("QUARKIT_MCP_URL");
        return new McpClient(url == null || url.isBlank() ? DEFAULT_URL : url);
    }

    public URI url() {
        return url;
    }

    /**
     * Calls the tool {@code name} with its arguments (the null values are not sent).
     */
    public ToolResult callTool(String name, Map<String, ?> arguments) {
        ObjectNode params = JSON.createObjectNode().put("name", name);
        ObjectNode args = params.putObject("arguments");
        arguments.forEach((k, v) -> {
            if (v != null) {
                args.set(k, JSON.valueToTree(v));
            }
        });
        JsonNode result = request("tools/call", name, params);
        StringBuilder text = new StringBuilder();
        for (JsonNode content : result.path("content")) {
            if ("text".equals(content.path("type").asText())) {
                text.append(text.isEmpty() ? "" : "\n").append(content.path("text").asText());
            }
        }
        return new ToolResult(text.toString(), result.path("isError").asBoolean(false), result);
    }

    /**
     * The tools of the server: name, description and inputSchema (discovery).
     */
    public JsonNode listTools() {
        return request("tools/list", null, JSON.createObjectNode()).path("tools");
    }

    private JsonNode request(String method, String toolName, ObjectNode params) {
        long id = ids.incrementAndGet();
        ObjectNode meta = params.putObject("_meta");
        meta.put("io.modelcontextprotocol/protocolVersion", PROTOCOL_VERSION);
        meta.putObject("io.modelcontextprotocol/clientInfo").put("name", "quarkit-script").put("version", "1.0");
        meta.putObject("io.modelcontextprotocol/clientCapabilities");
        ObjectNode body = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", id).put("method", method);
        body.set("params", params);

        HttpRequest.Builder builder = HttpRequest.newBuilder(url)
                .timeout(Duration.ofMinutes(10))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", PROTOCOL_VERSION)
                .header("Mcp-Method", method)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (toolName != null) {
            builder.header("Mcp-Name", toolName);
        }
        HttpResponse<String> response;
        try {
            response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new McpException("Cannot reach the MCP server " + url + " ("
                    + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName())
                    + "). Make sure it is running (QUARKIT_MCP_URL)", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new McpException("Interrupted while calling " + url, e);
        }
        if (response.statusCode() / 100 != 2) {
            throw new McpException("HTTP " + response.statusCode() + " from " + url + ": " + response.body(), null);
        }
        JsonNode rpc = parse(response, id);
        if (rpc.has("error")) {
            throw new McpException(method + " failed: " + rpc.path("error").path("message").asText(rpc.path("error").toString()),
                    null);
        }
        return rpc.path("result");
    }

    /**
     * The JSON-RPC response: the body, or the {@code data:} of the event of a {@code text/event-stream} with the id of
     * the request.
     */
    private static JsonNode parse(HttpResponse<String> response, long id) {
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        try {
            if (!contentType.startsWith("text/event-stream")) {
                return JSON.readTree(response.body());
            }
            StringBuilder data = new StringBuilder();
            for (String line : (response.body() + "\n\n").split("\n")) {
                if (line.startsWith("data:")) {
                    data.append(line.substring(5).trim());
                } else if (line.isBlank() && !data.isEmpty()) {
                    JsonNode event = JSON.readTree(data.toString());
                    if (event.path("id").asLong(-1) == id) {
                        return event;
                    }
                    data.setLength(0);
                }
            }
            throw new McpException("No response with the id " + id + " in the event stream", null);
        } catch (IOException e) {
            throw new McpException("Invalid JSON-RPC response: " + e.getMessage(), e);
        }
    }
}
