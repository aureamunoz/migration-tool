package dev.snowdrop.mtool.model.analyze.match;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * A typed match returned by a scanner for a query, stored in {@link dev.snowdrop.mtool.model.analyze.Result#result()}.
 * <p>
 * The interface is sealed: a consumer (report, migration spec, ...) can switch over all the kinds of matches and the
 * compiler checks that none is forgotten.
 * <p>
 * The JSON of a match holds its kind in the property {@code type} (e.g. {@code "type": "annotation"}), so that a report
 * written by {@code analyze} can be read back, e.g. by {@code transform}. A new match must be added to {@code permits}
 * and to {@link JsonSubTypes}.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = AnnotationMatch.class, name = "annotation"),
        @JsonSubTypes.Type(value = BuildToolMatch.class, name = "build-tool"),
        @JsonSubTypes.Type(value = DependencyMatch.class, name = "dependency"),
        @JsonSubTypes.Type(value = FileContentMatch.class, name = "file-content"),
        @JsonSubTypes.Type(value = FrameworkMatch.class, name = "framework"),
        @JsonSubTypes.Type(value = JavaTypeMatch.class, name = "java-type"),
        @JsonSubTypes.Type(value = JavaVersionMatch.class, name = "java-version"),
        @JsonSubTypes.Type(value = RecipeMatch.class, name = "recipe")
})
public sealed interface Match permits AnnotationMatch, BuildToolMatch, DependencyMatch, FileContentMatch, FrameworkMatch,
        JavaTypeMatch, JavaVersionMatch, RecipeMatch {

    /**
     * The value of a field which applies to the query but cannot be found, e.g. the version of a build tool without
     * wrapper. A field which does not apply to the query is null, and left out of the JSON.
     */
    String UNKNOWN = "unknown";

    /**
     * The match result as one line of text, used by example by the mtool client to display the results as ascii, HTML tables,
     * logs.
     * <p>
     * Each match must override it.
     * {@code toString()} of a record.
     */
    @Override
    String toString();
}
