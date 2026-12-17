package dev.snowdrop.mtool.model.analyze.match;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Match of an OpenRewrite search recipe (from its SearchResults data table) which has no match of its own: the fallback of
 * the openrewrite scanner, e.g. for the query {@code source.file}. The recipes with a match of their own return it:
 * {@link AnnotationMatch} for {@code java.annotation}, {@link FileContentMatch} for {@code properties.key}.
 *
 * @param recipe the recipe which found the match, e.g. "Find annotations `org.springframework.stereotype.Controller`"
 * @param description the description of the search marker: null when the recipe does not give one
 * @param location the source file, relative to the application, and the text found (the trimmed printed tree of the
 *        element marked, e.g. {@code @Controller}): OpenRewrite does not give the position
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RecipeMatch(String recipe, String description, Location location) implements Match {

    /**
     * @return e.g. {@code src/main/java/com/todo/app/TaskController.java | @Controller | Find annotations `...`}
     */
    @Override
    public String toString() {
        return location + " | " + location.text() + " | " + recipe;
    }
}
