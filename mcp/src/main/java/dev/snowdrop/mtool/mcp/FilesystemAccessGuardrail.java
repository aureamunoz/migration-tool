package dev.snowdrop.mtool.mcp;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Optional;

import io.quarkiverse.mcp.server.ToolCallException;
import io.quarkiverse.mcp.server.ToolInputGuardrail;
import io.vertx.core.json.JsonObject;
import dev.snowdrop.mtool.mcp.plan.PlanLoader;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

@Singleton
public class FilesystemAccessGuardrail implements ToolInputGuardrail {

    private static final Logger LOG = Logger.getLogger(FilesystemAccessGuardrail.class);

    // output_path: the analyze tool writes the reports (JSON, Markdown, YAML) to this file and next to it
    private static final List<String> PATH_ARG_NAMES = List.of("project_path", "output_path", "target", "source");

    @ConfigProperty(name = "quarkit.allowed-dirs", defaultValue = ".")
    List<String> allowedDirs;

    @ConfigProperty(name = "quarkit.plans-dir")
    Optional<Path> plansDir;

    @Override
    public void apply(ToolInputContext context) {
        List<Path> allowed = allowedDirs.stream()
                .map(d -> Paths.get(d).toAbsolutePath().normalize())
                .toList();

        JsonObject args = context.getArguments();
        for (String argName : PATH_ARG_NAMES) {
            String value = args.getString(argName);
            if (value != null) {
                validatePath(value, argName, allowed);
            }
        }
        // query: the analyze tool reads the plan file when the query is the path of a YAML or JSON file
        String query = args.getString("query");
        // A file is checked (a path, or a plan of the working directory): a plan of the JAR or of a configured
        // quarkit.plans-dir (set by whoever starts the server, as quarkit.allowed-dirs) is not
        // The value as given, so that a '..' is rejected (a name of the working directory resolves to the same file)
        if (AnalyzeTools.isPlanFile(query) && locatePlan(query) instanceof PlanLoader.Source.File) {
            validatePath(query.trim(), "query", allowed);
        }
    }

    /** The plan to read, or null when it does not exist: nothing is read, and the tool tells it. */
    private PlanLoader.Source locatePlan(String query) {
        try {
            return PlanLoader.locate(query, plansDir);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void validatePath(String pathStr, String argName, List<Path> allowed) {
        if (pathStr.contains("..")) {
            throw new ToolCallException(
                    "Access denied: path traversal ('..') not permitted in argument '" + argName + "'");
        }

        Path requested = Paths.get(pathStr).toAbsolutePath().normalize();
        boolean isAllowed = allowed.stream().anyMatch(requested::startsWith);
        if (!isAllowed) {
            LOG.warnf("Blocked access to '%s' (argument '%s') — not within allowed directories: %s",
                    requested, argName, allowed);
            // The filesystem root (e.g. "/") has no name element: Path.subpath(0, 0) would throw an IllegalArgumentException
            String suggestedDir = requested.getNameCount() == 0
                    ? requested.toString()
                    : requested.getRoot()
                            .resolve(requested.subpath(0, Math.min(2, requested.getNameCount())))
                            .toString();
            throw new ToolCallException(
                    "Access denied: path '" + requested + "' is outside the allowed directories " + allowed + ".\n"
                            + "To grant access, the user must restart the MCP server with the directory added to the "
                            + "property quarkit.allowed-dirs, either as a system property or as an environment variable:\n"
                            + "  java -Dquarkit.allowed-dirs=" + suggestedDir + " -jar mcp-<version>-<stdio|http>.jar\n"
                            + "  QUARKIT_ALLOWED_DIRS=" + suggestedDir + " jbang <mcp|mcp-http>@quarkit\n"
                            + "  acp mcp serve -e QUARKIT_ALLOWED_DIRS=" + suggestedDir + " <id>\n"
                            + "Tell the user to update the configuration of their MCP server accordingly.");
        }
    }
}