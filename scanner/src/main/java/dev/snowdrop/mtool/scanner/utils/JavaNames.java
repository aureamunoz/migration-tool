package dev.snowdrop.mtool.scanner.utils;

import java.util.Collection;
import java.util.Set;

/**
 * Resolves a type name written in a Java file to its fully qualified name, from the imports of the file only (no
 * classpath, no index of the project).
 */
public final class JavaNames {

    /**
     * The annotations of {@code java.lang}, used without import.
     */
    private static final Set<String> JAVA_LANG_ANNOTATIONS = Set.of("Override", "Deprecated", "SuppressWarnings",
            "FunctionalInterface", "SafeVarargs");

    private JavaNames() {
    }

    /**
     * The FQN of a type name as written in a file, or null when it cannot be resolved:
     * <ul>
     * <li>{@code Entity} with {@code import jakarta.persistence.Entity}: {@code jakarta.persistence.Entity}</li>
     * <li>{@code Outer.Inner} with {@code import demo.Outer}: {@code demo.Outer.Inner}</li>
     * <li>{@code jakarta.persistence.Entity}, a name which starts with a package (lower case): the name</li>
     * <li>a name imported with a wildcard, or of the package of the file: null, as several types could match</li>
     * </ul>
     *
     * @param written the name as written, with or without '@'
     * @param imports the single-type imports of the file (static imports included), may be empty
     */
    public static String qualify(String written, Collection<String> imports) {
        if (written == null || written.isBlank()) {
            return null;
        }
        String name = written.startsWith("@") ? written.substring(1).trim() : written.trim();
        int dot = name.indexOf('.');
        String first = dot < 0 ? name : name.substring(0, dot);
        String imported = imports.stream().filter(i -> i.equals(first) || i.endsWith("." + first)).findFirst()
                .orElse(null);
        if (imported != null) {
            return imported + (dot < 0 ? "" : name.substring(dot));
        }
        return dot > 0 && Character.isLowerCase(first.charAt(0)) ? name : null;
    }

    /**
     * The FQN of an annotation as written in a file: {@link #qualify}, and the annotations of {@code java.lang}
     * ({@code @Override}, ...) which are used without import.
     */
    public static String qualifyAnnotation(String written, Collection<String> imports) {
        String fqn = qualify(written, imports);
        if (fqn == null && written != null) {
            String name = written.startsWith("@") ? written.substring(1).trim() : written.trim();
            if (JAVA_LANG_ANNOTATIONS.contains(name)) {
                return "java.lang." + name;
            }
        }
        return fqn;
    }
}
