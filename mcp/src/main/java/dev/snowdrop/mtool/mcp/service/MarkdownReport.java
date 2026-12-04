package dev.snowdrop.mtool.mcp.service;

import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.qute.TemplateInstance;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Markdown report built from the JSON analyze report: this class extracts the values from the JSON, the Qute template
 * {@code templates/MarkdownReport/report.md} lays them out. It produces the same output as the jq program
 * {@code mcp/skills/analyze/report.jq} (same sections, same order): keep both in sync.
 */
@ApplicationScoped
public class MarkdownReport implements ReportGenerator {

    public static final String EXTENSION = ".md";

    private static final String PATH_PREFIX = "Path: ";
    private static final String TEXT_MARKER = "text: ";
    private static final String DEPENDENCY_SEPARATOR = " | ";

    @Override
    public String name() {
        return "Markdown";
    }

    @Override
    public List<String> types() {
        return List.of("markdown", "md");
    }

    @Override
    public String extension() {
        return EXTENSION;
    }

    @Override
    public String generate(JsonNode report) {
        return toMarkdown(report);
    }

    /**
     * Data of the Qute template {@code templates/MarkdownReport/report.md}, which lays out the Markdown report.
     */
    record report(String summary, List<Count> queries, List<Count> fileTypes, List<Issue> issues,
            List<String> javaFiles, List<JavaType> types, List<Count> annotations, List<String> dependencies,
            List<String> properties, String outputPath) implements TemplateInstance {
    }

    /** A name with its number of matches or occurrences. */
    public record Count(String name, long count) {
    }

    /** A query without matches ({@code reason} = "no matches") or with an error ({@code reason} = the error). */
    public record Issue(String query, String reason) {
    }

    /** A Java type: {@code kind} is "class" or "interface". */
    public record JavaType(String name, String kind) {
    }

    public String toMarkdown(JsonNode report) {
        List<JsonNode> queries = StreamSupport.stream(report.path("queries").spliterator(), false).toList();

        List<Count> perQuery = queries.stream()
                .map(q -> new Count(q.path("query").asText(), q.path("count").asInt()))
                .toList();

        List<Count> perFileType = report.path("matchesPerFileType").properties().stream()
                .map(e -> new Count(e.getKey(), e.getValue().asInt()))
                .toList();

        List<Issue> unmatchedOrErrors = queries.stream()
                .filter(q -> q.path("count").asInt() == 0 || hasError(q))
                .map(q -> new Issue(q.path("query").asText(), hasError(q) ? q.get("error").asText() : "no matches"))
                .toList();

        List<String> javaFiles = queries.stream()
                .filter(q -> q.path("query").asText().startsWith("java "))
                .flatMap(MarkdownReport::results)
                .map(MarkdownReport::filePath)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();

        List<JavaType> types = Stream.concat(
                matches(queries, "java class all").map(r -> new JavaType(text(r), "class")),
                matches(queries, "java interface all").map(r -> new JavaType(text(r), "interface")))
                .toList();

        List<Count> annotations = matches(queries, "java annotation all")
                .map(r -> r.path("name").asText())
                .collect(Collectors.groupingBy(Function.identity(), TreeMap::new, Collectors.counting()))
                .entrySet().stream()
                .map(e -> new Count(e.getKey(), e.getValue()))
                .toList();

        List<String> dependencies = matches(queries, "pom dependency all")
                .map(MarkdownReport::dependency)
                .toList();

        List<String> properties = matches(queries, "properties all")
                .map(MarkdownReport::text)
                .toList();

        return new report(report.path("summary").asText("null"), perQuery, perFileType, unmatchedOrErrors, javaFiles,
                types, annotations, dependencies, properties, report.path("outputPath").asText("null")).render();
    }

    private static boolean hasError(JsonNode query) {
        JsonNode error = query.get("error");
        return error != null && !error.isNull();
    }

    private static Stream<JsonNode> results(JsonNode query) {
        return StreamSupport.stream(query.path("matches").spliterator(), false)
                .map(m -> m.path("result"));
    }

    private static Stream<JsonNode> matches(List<JsonNode> queries, String query) {
        return queries.stream()
                .filter(q -> query.equals(q.path("query").asText()))
                .flatMap(MarkdownReport::results);
    }

    private static String filePath(JsonNode result) {
        return result.isObject() ? result.path("filePath").asText(null) : after(result.asText(), PATH_PREFIX, ",");
    }

    /** The value after {@code text: }, e.g. the class name or the {@code key=value} property. */
    private static String text(JsonNode result) {
        String s = result.asText();
        int i = s.indexOf(TEXT_MARKER);
        return i < 0 ? "null" : s.substring(i + TEXT_MARKER.length());
    }

    private static String dependency(JsonNode result) {
        String s = result.asText();
        int i = s.indexOf(DEPENDENCY_SEPARATOR);
        return i < 0 ? "null" : s.substring(i + DEPENDENCY_SEPARATOR.length());
    }

    /** The value after the leading {@code prefix}, up to {@code end} (excluded) or the end of the string. */
    private static String after(String s, String prefix, String end) {
        if (!s.startsWith(prefix) || s.length() == prefix.length()) {
            return null;
        }
        int j = s.indexOf(end, prefix.length());
        return j < 0 ? s.substring(prefix.length()) : s.substring(prefix.length(), j);
    }
}
