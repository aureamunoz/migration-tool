package dev.snowdrop.mtool.model.java;

import dev.snowdrop.mtool.model.analyze.AnnotationInfo;

import java.util.List;
import java.util.Set;

/**
 * A field, or a constant of an interface.
 *
 * @param initialValue the source text of the initial value, e.g. {@code "/owners"} with its quotes,
 *        or {@code null} when the field has none
 */
public record JavaField(
        String name,
        String typeName,
        Set<JavaModifier> modifiers,
        List<AnnotationInfo> annotations,
        String initialValue) {

    public JavaField(String name, String typeName, Set<JavaModifier> modifiers, List<AnnotationInfo> annotations) {
        this(name, typeName, modifiers, annotations, null);
    }
}
