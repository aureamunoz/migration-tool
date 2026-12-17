package dev.snowdrop.mtool.model.analyze.match;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Match of the query {@code find java.annotation is 'Entity'} (or {@code find all java.annotation}): an annotation of
 * the source code.
 *
 * @param name the simple name of the annotation, also when it is written with its FQN, e.g. "Table"
 * @param fqn the fully qualified name of the annotation, e.g. "jakarta.persistence.Table", to tell
 *        {@code jakarta.persistence.Entity} from {@code javax.persistence.Entity}; null (left out of the JSON) when the
 *        scanner cannot resolve it, e.g. an annotation imported with a wildcard or of the same package as the file
 * @param arguments the arguments, in the order of the source: the single value of {@code @Path("/tasks")} is the
 *        argument "value"
 * @param location the file, the start and the end (exclusive) of the annotation, its source as text (e.g.
 *        {@code @Table(name = "tasks")}) and the line where it starts
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AnnotationMatch(String name, String fqn, Map<String, String> arguments, Location location)
        implements
            Match {

    public AnnotationMatch {
        arguments = arguments == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
    }

    public boolean hasArgument(String key, String value) {
        return value.equals(arguments.get(key));
    }

    public String getArgument(String key) {
        return arguments.get(key);
    }

    /**
     * @return e.g. {@code src/main/java/demo/Task.java:7:1 | @jakarta.persistence.Table{name="tasks"}}, with the simple
     *         name when the FQN is not known
     */
    @Override
    public String toString() {
        return location + " | @" + (fqn != null ? fqn : name) + (arguments.isEmpty() ? "" : arguments.toString());
    }
}
