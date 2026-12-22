package dev.snowdrop.mtool.mcp.plan;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.MapTo;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.match.Match;

/**
 * Computes the value of a field of migration-spec.yaml from the matches of a plan query (F2 of #472).
 */
public final class OutputMapper {

    /**
     * Value of a field of migration-spec.yaml.
     *
     * @param to the path of the field in migration-spec.yaml
     * @param value the value, null when there is none
     * @param warning why there is no value, null when there is no problem
     */
    public record Output(String to, Object value, String warning) {
    }

    /** {@code true} when there is at least one match. */
    public static final String EXISTS = "exists";

    /** The number of matches. */
    public static final String COUNT = "count";

    /** {@code low}, {@code medium} or {@code high} from the number of matches, as planning.md of the skill. */
    public static final String COMPLEXITY = "complexity";

    // Path of a field of the match, e.g. result.version or result.location.file
    private static final Pattern PATH = Pattern.compile("result(\\.[A-Za-z_][A-Za-z0-9_]*)+");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private OutputMapper() {
    }

    /**
     * {@code true} when {@code from} is {@code exists}, {@code count}, {@code complexity} or the path of a field of the
     * match, e.g. {@code result.version}.
     */
    public static boolean isValidFrom(String from) {
        return EXISTS.equals(from) || COUNT.equals(from) || COMPLEXITY.equals(from) || PATH.matcher(from).matches();
    }

    /**
     * Computes the value of {@code mapTo.to()} from the matches of the query.
     * <p>
     * With a path, all the matches must give the same value: when they give different values, there is no value and a
     * warning, because the first one must not be taken silently (the query must filter, e.g.
     * {@code find application.framework.version is 'spring-boot'}). No match, or only matches without the field (e.g.
     * a null version), gives no value and a warning too.
     */
    public static Output map(MapTo mapTo, List<Result> matches) {
        String from = mapTo.from();
        return switch (from) {
            case EXISTS -> new Output(mapTo.to(), !matches.isEmpty(), null);
            case COUNT -> new Output(mapTo.to(), matches.size(), null);
            case COMPLEXITY -> new Output(mapTo.to(), complexity(matches.size()), null);
            default -> path(mapTo, matches);
        };
    }

    /** Levels of planning.md (quarkusio/skills): fewer than 10 components low, 10 to 50 medium, more than 50 high. */
    static String complexity(int components) {
        if (components < 10) {
            return "low";
        }
        return components <= 50 ? "medium" : "high";
    }

    private static Output path(MapTo mapTo, List<Result> matches) {
        String path = mapTo.from();
        // result.location.file -> [location, file]: the fields read in the match
        List<String> fields = List.of(path.substring("result.".length()).split("\\."));
        Set<Object> values = new LinkedHashSet<>();
        for (Result result : matches) {
            if (result.result() == null) {
                continue;
            }
            if (!hasField(result.result().getClass(), fields)) {
                return new Output(mapTo.to(), null, "the match " + typeName(result.result()) + " has no field " + path);
            }
            JsonNode node = MAPPER.valueToTree(result.result());
            for (String field : fields) {
                node = node.path(field);
            }
            if (!node.isMissingNode() && !node.isNull()) {
                values.add(node.isValueNode() ? MAPPER.convertValue(node, Object.class) : node.toString());
            }
        }
        if (values.size() > 1) {
            return new Output(mapTo.to(), null, matches.size() + " matches with different values for " + path + ": "
                    + values + ". Filter the query to keep one match");
        }
        if (values.isEmpty()) {
            // Not silent: an existing migration-spec.yaml keeps its old value for this field
            return new Output(mapTo.to(), null, matches.isEmpty()
                    ? "no match for " + path
                    : matches.size() + " match(es) without a value for " + path);
        }
        return new Output(mapTo.to(), values.iterator().next(), null);
    }

    /**
     * {@code true} when the record has the fields, e.g. {@code [location, file]}: a typo in the plan must not look like
     * a match without value.
     */
    private static boolean hasField(Class<?> type, List<String> fields) {
        if (fields.isEmpty()) {
            return true;
        }
        if (!type.isRecord()) {
            // e.g. a Map (the arguments of an annotation): the keys are not known in advance
            return Map.class.isAssignableFrom(type) && fields.size() == 1;
        }
        return Arrays.stream(type.getRecordComponents())
                .filter(component -> component.getName().equals(fields.get(0)))
                .anyMatch(component -> hasField(component.getType(), fields.subList(1, fields.size())));
    }

    /** The name of the match in the JSON report, e.g. {@code framework}. */
    private static String typeName(Match match) {
        JsonSubTypes subTypes = Match.class.getAnnotation(JsonSubTypes.class);
        return Arrays.stream(subTypes.value())
                .filter(type -> type.value().equals(match.getClass()))
                .map(JsonSubTypes.Type::name)
                .findFirst()
                .orElse(match.getClass().getSimpleName());
    }
}
