package dev.snowdrop.mtool.mcp.plan;

import java.util.List;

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

    private OutputMapper() {
    }

    public static Output map(MapTo mapTo, List<Result> matches) {
        throw new UnsupportedOperationException("TODO");
    }
}
