package dev.snowdrop.mtool.model.analyze.match;

/**
 * Match of a text found in the content of a file:
 * <ul>
 * <li>a regular expression, e.g. the query {@code find properties.key is 'spring.datasource.*'} of the file-search
 * scanner: the text is the first group of the regular expression when it has one, e.g. "spring.datasource.url",
 * otherwise the whole match</li>
 * <li>a node of the syntax tree, e.g. the queries
 * {@code java.import}, {@code find all properties} or {@code find all html} of the treesitter scanner: the text is the
 * source of the node, e.g. the imported name "org.springframework.web.bind.annotation.GetMapping"</li>
 * <li>a property found by the openrewrite scanner ({@code find properties.key is 'spring.datasource.*'}): the text is
 * the key, the line the property; OpenRewrite does not give the position</li>
 * </ul>
 * Everything is in the location: the file relative to the application, the start and the end (exclusive) of the text,
 * the text and the line where it starts.
 *
 * @param location where the match is and what was matched
 */
public record FileContentMatch(Location location) implements Match {

    /**
     * @return e.g. {@code src/main/resources/application.properties:5:1 | spring.datasource.url=jdbc:mysql://...}
     */
    @Override
    public String toString() {
        return location + " | " + location.lineContent();
    }
}
