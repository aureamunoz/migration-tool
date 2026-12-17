package dev.snowdrop.mtool.scanner.utils;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class JavaNamesTest {

    private static final Set<String> IMPORTS = Set.of("jakarta.persistence.Entity", "demo.api.Outer");

    @Test
    void imported() {
        assertEquals("jakarta.persistence.Entity", JavaNames.qualify("Entity", IMPORTS));
        assertEquals("jakarta.persistence.Entity", JavaNames.qualify("@Entity", IMPORTS));
        // Not a suffix of another name: "Entity" does not resolve to "MyEntity"
        assertNull(JavaNames.qualify("Entity", Set.of("demo.MyEntity")));
    }

    @Test
    void nestedInAnImportedType() {
        assertEquals("demo.api.Outer.Inner", JavaNames.qualify("Outer.Inner", IMPORTS));
    }

    @Test
    void writtenWithItsFqn() {
        assertEquals("javax.persistence.Entity", JavaNames.qualify("javax.persistence.Entity", IMPORTS));
        // Upper case first segment, not imported: a nested type of an unknown type
        assertNull(JavaNames.qualify("Unknown.Inner", IMPORTS));
    }

    @Test
    void notResolved() {
        assertNull(JavaNames.qualify("Table", IMPORTS));
        assertNull(JavaNames.qualify(null, IMPORTS));
        assertNull(JavaNames.qualify(" ", IMPORTS));
    }

    @Test
    void javaLangAnnotations() {
        assertEquals("java.lang.Override", JavaNames.qualifyAnnotation("@Override", List.of()));
        assertEquals("java.lang.Deprecated", JavaNames.qualifyAnnotation("Deprecated", List.of()));
        // An import wins over java.lang
        assertEquals("demo.Deprecated", JavaNames.qualifyAnnotation("Deprecated", List.of("demo.Deprecated")));
        // Only for annotations
        assertNull(JavaNames.qualify("Override", List.of()));
    }
}
