package dev.snowdrop.mtool.model.analyze.match;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import dev.snowdrop.mtool.model.java.JavaTypeKind;

/**
 * Match of the queries {@code find java.class} and {@code find java.interface}: a type declared in the source code,
 * whatever the scanner (treesitter, openrewrite). A field the scanner cannot provide is null, and left out of the JSON.
 *
 * @param name the fully qualified name of the type, e.g. "com.todo.app.TaskController" (with its outer type for a nested
 *        type, e.g. "com.todo.app.Outer.Inner")
 * @param kind the kind of the type: null when the scanner does not provide it (openrewrite)
 * @param superclass the class extended, e.g. "org.springframework.data.repository.CrudRepository": its fully qualified
 *        name when the scanner resolves it (openrewrite, or an import of the file for treesitter), otherwise its name as
 *        written. Null when the type does not declare one
 * @param interfaces the interfaces implemented (extended by an interface), resolved like the superclass, empty when none
 * @param location the source file, relative to the application; for treesitter, the start and the end of the name of the
 *        type, the name as text and the line where it is declared
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record JavaTypeMatch(String name, JavaTypeKind kind, String superclass, List<String> interfaces,
        Location location) implements Match {

    public JavaTypeMatch {
        interfaces = interfaces == null ? List.of() : List.copyOf(interfaces);
    }

    /**
     * @return e.g. {@code src/main/java/com/todo/app/TaskController.java:7:14 | com.todo.app.TaskController}
     */
    @Override
    public String toString() {
        return location + " | " + name;
    }
}
