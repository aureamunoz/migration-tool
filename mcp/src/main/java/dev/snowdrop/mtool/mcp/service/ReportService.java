package dev.snowdrop.mtool.mcp.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.arc.All;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Generates the reports requested by the {@code report_type} argument of the analyze tool, next to the JSON analyze
 * report: {@code /a/quarkit-analyze.json} gives e.g. {@code /a/quarkit-analyze.md} or {@code /a/quarkit-analyze.yml}.
 * The JSON report itself is always written by the tool: {@value #JSON} needs no generator.
 */
@ApplicationScoped
public class ReportService {

    public static final String JSON = "json";
    public static final String JSON_EXTENSION = ".json";

    @Inject
    @All
    List<ReportGenerator> generators;

    /**
     * All the values accepted by {@code report_type}: {@value #JSON}, then the types of the generators.
     */
    public List<String> types() {
        return Stream.concat(Stream.of(JSON), sortedGenerators().flatMap(g -> g.types().stream())).toList();
    }

    /**
     * The generator handling the {@code type} (case-insensitive), empty for {@value #JSON} or an unknown type.
     */
    public Optional<ReportGenerator> generator(String type) {
        String t = type == null ? "" : type.trim().toLowerCase();
        return generators.stream().filter(g -> g.types().contains(t)).findFirst();
    }

    /**
     * Generates the report next to the JSON file {@code jsonPath} and returns its path.
     */
    public Path write(ReportGenerator generator, JsonNode report, Path jsonPath) throws IOException {
        Path reportPath = pathFor(jsonPath, generator.extension());
        if (reportPath.getParent() != null) {
            Files.createDirectories(reportPath.getParent());
        }
        Files.writeString(reportPath, generator.generate(report));
        return reportPath;
    }

    /**
     * Path of a report derived from the path of the JSON report: the extension {@code .json} is replaced by
     * {@code extension} (or {@code extension} is appended when the JSON path has another extension).
     */
    public static Path pathFor(Path jsonPath, String extension) {
        String name = jsonPath.getFileName().toString();
        String base = name.endsWith(JSON_EXTENSION) ? name.substring(0, name.length() - JSON_EXTENSION.length()) : name;
        return jsonPath.resolveSibling(base + extension);
    }

    private Stream<ReportGenerator> sortedGenerators() {
        return generators.stream().sorted(Comparator.comparing(g -> g.types().get(0)));
    }
}
