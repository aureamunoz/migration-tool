package dev.snowdrop.mtool.model.analyze.match;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A position in a file, 1-based like the editors.
 *
 * @param line the line
 * @param column the column, null when the scanner does not know it
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Position(int line, Integer column) {

    public Position {
        if (line < 1 || (column != null && column < 1)) {
            throw new IllegalArgumentException("1-based position expected: " + line + ":" + column);
        }
    }

    /**
     * @return {@code 20}, or {@code 20:9} with the column
     */
    @Override
    public String toString() {
        return column == null ? String.valueOf(line) : line + ":" + column;
    }
}
