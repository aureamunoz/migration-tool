package dev.snowdrop.mtool.model.analyze;

import dev.snowdrop.mtool.model.analyze.match.Match;

/**
 * A single scanner result: the id of the query which produced it, the scanner which ran the query and the typed
 * {@link Match} describing what was found.
 */
public record Result(String id, String scannerType, Match result) {
}
