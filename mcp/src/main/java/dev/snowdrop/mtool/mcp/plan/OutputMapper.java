package dev.snowdrop.mtool.mcp.plan;

import java.util.List;
import java.util.regex.Pattern;

import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.MapTo;
import dev.snowdrop.mtool.model.analyze.Result;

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

    private OutputMapper() {
    }

    /**
     * {@code true} when {@code from} is {@code exists}, {@code count}, {@code complexity} or the path of a field of the
     * match, e.g. {@code result.version}.
     */
    public static boolean isValidFrom(String from) {
        return EXISTS.equals(from) || COUNT.equals(from) || COMPLEXITY.equals(from) || PATH.matcher(from).matches();
    }

    public static Output map(MapTo mapTo, List<Result> matches) {
        throw new UnsupportedOperationException("TODO");
    }
}
