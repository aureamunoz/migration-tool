package dev.snowdrop.mtool.mcp.service;

import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import com.fasterxml.jackson.databind.JsonNode;
import dev.snowdrop.mtool.model.analyze.ScannerType;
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
    record report(String summary, String plan, String precondition, List<Count> queries, List<Count> fileTypes,
            List<Issue> issues,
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
                .map(q -> new Count(id(q), q.path("count").asInt()))
                .toList();

        List<Count> perFileType = report.path("matchesPerFileType").properties().stream()
                .map(e -> new Count(e.getKey(), e.getValue().asInt()))
                .toList();

        List<Issue> unmatchedOrErrors = queries.stream()
                .filter(q -> q.path("count").asInt() == 0 || hasError(q))
                .map(q -> new Issue(id(q), hasError(q) ? q.get("error").asText() : "no matches"))
                .toList();

        List<String> javaFiles = queries.stream()
                .flatMap(q -> StreamSupport.stream(q.path("matches").spliterator(), false))
                .filter(m -> m.path("id").asText().startsWith("java-"))
                .map(m -> m.path("result"))
                .map(MarkdownReport::filePath)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();

        List<JavaType> types = Stream.concat(
                matches(queries, "java-class").map(r -> new JavaType(text(r), "class")),
                matches(queries, "java-interface").map(r -> new JavaType(text(r), "interface")))
                .toList();

        List<Count> annotations = matches(queries, "java-annotation")
                .map(r -> r.path("name").asText())
                .collect(Collectors.groupingBy(Function.identity(), TreeMap::new, Collectors.counting()))
                .entrySet().stream()
                .map(e -> new Count(e.getKey(), e.getValue()))
                .toList();

        List<String> dependencies = matches(queries, "pom-dependency")
                .map(MarkdownReport::dependency)
                .toList();

        List<String> properties = matches(queries, "properties-")
                .map(MarkdownReport::text)
                .toList();

        JsonNode precondition = report.path("precondition");
        String preconditionText = precondition.isObject()
                ? precondition.path("query").asText() + (precondition.path("matched").asBoolean() ? " (matched)"
                        : precondition.hasNonNull("error") ? " (error: " + precondition.path("error").asText() + ")"
                                : " (not met)")
                : null;
        return new report(report.path("summary").asText("null"), report.path("plan").asText(null), preconditionText,
                perQuery, perFileType, unmatchedOrErrors, javaFiles,
                types, annotations, dependencies, properties, report.path("outputPath").asText("null")).render();
    }

    private static boolean hasError(JsonNode query) {
        JsonNode error = query.get("error");
        return error != null && !error.isNull();
    }

    /**
     * The results of the matches with the id {@code resultId} (e.g. {@code java-class}), found by the TreeSitter scanner
     * whose text format is parsed by this report: from any query, inline or of a plan.
     */
    private static Stream<JsonNode> matches(List<JsonNode> queries, String resultId) {
        return queries.stream()
                .flatMap(q -> StreamSupport.stream(q.path("matches").spliterator(), false))
                .filter(m -> resultId.equals(m.path("id").asText())
                        && ScannerType.TREESITTER.label().equals(m.path("scannerType").asText()))
                .map(m -> m.path("result"));
    }

    /** The id of the query: the id of the plan query, or the query itself for an inline query. */
    private static String id(JsonNode query) {
        return query.path("id").asText(query.path("query").asText());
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
