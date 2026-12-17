package dev.snowdrop.mtool.scanner.openrewrite;

import java.util.List;
import java.util.Map;

import dev.snowdrop.mtool.model.analyze.match.AnnotationMatch;
import dev.snowdrop.mtool.model.analyze.match.FileContentMatch;
import dev.snowdrop.mtool.model.analyze.match.JavaTypeMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.analyze.match.RecipeMatch;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The matches built from the data tables of OpenRewrite: the same records as the other scanners for the same query.
 */
class OpenRewriteMatchTest {

    private static final String JAVA = "src/main/java/demo/Task.java";

    @Test
    void interfaces() {
        // The ClassHierarchy data table gives a comma-separated list
        assertEquals(List.of("java.io.Serializable", "java.lang.Comparable"),
                OpenRewriteQueryScanner.interfaces("java.io.Serializable, java.lang.Comparable"));
        assertEquals(List.of(), OpenRewriteQueryScanner.interfaces(""));
        assertEquals(List.of(), OpenRewriteQueryScanner.interfaces(null));
    }

    @Test
    void annotationWithoutArgument() {
        assertEquals(new AnnotationMatch("Controller", null, Map.of(), new Location(JAVA, null, null, "@Controller", null)),
                OpenRewriteQueryScanner.annotation(" @Controller ", Location.of(JAVA), null));
        // Written with its FQN: the simple name, as the treesitter scanner
        assertEquals("Controller", OpenRewriteQueryScanner
                .annotation("@org.springframework.stereotype.Controller", Location.of(JAVA), null).name());
    }

    @Test
    void annotationFqn() {
        // Written with its FQN
        assertEquals("org.springframework.stereotype.Controller", OpenRewriteQueryScanner
                .annotation("@org.springframework.stereotype.Controller", Location.of(JAVA), "Controller").fqn());
        // The pattern of FindAnnotations is a FQN: the annotations found are of this type
        assertEquals("jakarta.persistence.Table", OpenRewriteQueryScanner
                .annotation("@Table(name = \"tasks\")", Location.of(JAVA), "@jakarta.persistence.Table").fqn());
        // A simple name, or a wildcard: unknown
        assertEquals(null, OpenRewriteQueryScanner.annotation("@Table", Location.of(JAVA), "Table").fqn());
        assertEquals(null,
                OpenRewriteQueryScanner.annotation("@Table", Location.of(JAVA), "@jakarta.persistence.*").fqn());
        // java.lang
        assertEquals("java.lang.Override",
                OpenRewriteQueryScanner.annotation("@Override", Location.of(JAVA), null).fqn());
    }

    @Test
    void patternFqn() {
        assertEquals("jakarta.persistence.Entity", OpenRewriteQueryScanner.patternFqn("@jakarta.persistence.Entity"));
        assertEquals("jakarta.persistence.Table",
                OpenRewriteQueryScanner.patternFqn("@jakarta.persistence.Table(name = \"tasks\")"));
        assertEquals(null, OpenRewriteQueryScanner.patternFqn("Entity"));
        assertEquals(null, OpenRewriteQueryScanner.patternFqn("@jakarta..*"));
        assertEquals(null, OpenRewriteQueryScanner.patternFqn(null));
    }

    @Test
    void annotationArguments() {
        // The single value is the argument "value", the values are kept as written (as the treesitter scanner)
        assertEquals(Map.of("value", "\"/api\""),
                OpenRewriteQueryScanner.annotation("@Path(\"/api\")", Location.of(JAVA), null).arguments());
        AnnotationMatch table = OpenRewriteQueryScanner.annotation(
                "@Table(name = \"tasks\", uniqueConstraints = {@UniqueConstraint(columnNames = {\"a\", \"b\"})})",
                Location.of(JAVA), null);
        assertEquals("Table", table.name());
        assertEquals(List.of("name", "uniqueConstraints"), List.copyOf(table.arguments().keySet()));
        assertEquals("\"tasks\"", table.getArgument("name"));
        assertEquals("{@UniqueConstraint(columnNames = {\"a\", \"b\"})}", table.getArgument("uniqueConstraints"));
        // A comma or '=' in a string does not split
        assertEquals(Map.of("value", "\"a, b=c\""),
                OpenRewriteQueryScanner.annotation("@Query(\"a, b=c\")", Location.of(JAVA), null).arguments());
    }

    @Test
    void property() {
        // The key as text, the property as line (as the file-search scanner)
        assertEquals(new FileContentMatch(new Location("src/main/resources/application.properties", null, null,
                "spring.datasource.url", "spring.datasource.url=jdbc:mysql://127.0.0.1:3306/todo")),
                OpenRewriteQueryScanner.property("spring.datasource.url=jdbc:mysql://127.0.0.1:3306/todo",
                        "src/main/resources/application.properties"));
    }

    @Test
    void textForms() {
        assertEquals("src/main/java/demo/Hello.java | demo.Hello",
                new JavaTypeMatch("demo.Hello", null, "java.lang.Object", List.of(),
                        Location.of("src/main/java/demo/Hello.java")).toString());
        assertEquals("src/main/java/demo/Hello.java | Hello.java | Find files `**/*.java`",
                new RecipeMatch("Find files `**/*.java`", null,
                        new Location("src/main/java/demo/Hello.java", null, null, "Hello.java", null)).toString());
    }
}
