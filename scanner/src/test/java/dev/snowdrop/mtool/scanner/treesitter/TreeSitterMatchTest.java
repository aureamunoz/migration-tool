package dev.snowdrop.mtool.scanner.treesitter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.match.AnnotationMatch;
import dev.snowdrop.mtool.model.analyze.match.DependencyMatch;
import dev.snowdrop.mtool.model.analyze.match.FileContentMatch;
import dev.snowdrop.mtool.model.analyze.match.JavaTypeMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.analyze.match.Match;
import dev.snowdrop.mtool.model.analyze.match.Position;
import dev.snowdrop.mtool.model.java.JavaTypeKind;
import dev.snowdrop.mtool.model.parser.Query;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * The typed matches of the treesitter scanner: their location is 1-based, the end is exclusive, the columns are
 * characters (tree-sitter counts bytes).
 */
class TreeSitterMatchTest {

    private static final String JAVA = "src/main/java/demo/Hello.java";

    @TempDir
    Path app;

    private final TreeSitterQueryScanner scanner = new TreeSitterQueryScanner();

    private void write(String file, String content) throws IOException {
        Path path = app.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    private <M extends Match> List<M> query(Class<M> type, String fileType, String symbol, String operation,
            Map<String, String> keyValues) {
        Config config = new Config(app.toString(), null, null, null, false, null, "treesitter", null);
        return scanner.scansCodeFor(config, new Query(fileType, symbol, operation, keyValues)).stream()
                .map(r -> assertInstanceOf(type, r.result())).toList();
    }

    @Test
    void javaClass() throws IOException {
        write(JAVA, "package demo;\n\npublic class Hello {}\n");
        List<JavaTypeMatch> matches = query(JavaTypeMatch.class, "java", "class", "find all", Map.of());
        assertEquals(List.of(new JavaTypeMatch("demo.Hello", JavaTypeKind.CLASS, null, List.of(),
                new Location(JAVA, new Position(3, 14), new Position(3, 19), "Hello", "public class Hello {}"))),
                matches);
        assertEquals(JAVA + ":3:14 | demo.Hello", matches.get(0).toString());
    }

    @Test
    void javaClassHierarchy() throws IOException {
        // The superclass and the interfaces imported by the file are resolved, the others are kept as written
        write(JAVA, """
                package demo;

                import java.io.Serializable;

                public class Hello extends Base implements Serializable, Greeter {
                    interface Inner {}
                }
                """);
        List<JavaTypeMatch> classes = query(JavaTypeMatch.class, "java", "class", "find all", Map.of());
        assertEquals(1, classes.size());
        assertEquals("Base", classes.get(0).superclass());
        assertEquals(List.of("java.io.Serializable", "Greeter"), classes.get(0).interfaces());
        // A nested type: the name of its outer type in its FQN
        List<JavaTypeMatch> interfaces = query(JavaTypeMatch.class, "java", "interface", "find all", Map.of());
        assertEquals("demo.Hello.Inner", interfaces.get(0).name());
        assertEquals(JavaTypeKind.INTERFACE, interfaces.get(0).kind());
    }

    @Test
    void columnsInCharacters() throws IOException {
        // 'é' is 2 bytes in UTF-8: the column of the name is the one shown by the editors
        write(JAVA, "package demo;\n/* é */ public class Hello {}\n");
        Location location = query(JavaTypeMatch.class, "java", "class", "find all", Map.of()).get(0).location();
        assertEquals(new Position(2, 22), location.start());
        assertEquals(new Position(2, 27), location.end());
    }

    @Test
    void javaImport() throws IOException {
        write(JAVA, "package demo;\nimport org.springframework.web.bind.annotation.GetMapping;\nclass Hello {}\n");
        Location location = query(FileContentMatch.class, "java", "import", "find all", Map.of()).get(0).location();
        // The imported name, the line with the import
        assertEquals("org.springframework.web.bind.annotation.GetMapping", location.text());
        assertEquals("import org.springframework.web.bind.annotation.GetMapping;", location.lineContent());
        assertEquals(new Position(2, 8), location.start());
    }

    @Test
    void annotation() throws IOException {
        write(JAVA, """
                package demo;

                @Table(name = "tasks")
                class Hello {}
                """);
        List<AnnotationMatch> matches = query(AnnotationMatch.class, "java", "annotation", "find",
                Map.of("name", "Table"));
        assertEquals(List.of(new AnnotationMatch("Table", null, Map.of("name", "\"tasks\""),
                new Location(JAVA, new Position(3, 1), new Position(3, 23), "@Table(name = \"tasks\")",
                        "@Table(name = \"tasks\")"))),
                matches);
        assertEquals(JAVA + ":3:1 | @Table{name=\"tasks\"}", matches.get(0).toString());
    }

    @Test
    void annotationFqnTellsJakartaFromJavax() throws IOException {
        // The same simple name, two packages: the FQN comes from the import of each file
        write("src/main/java/demo/A.java", "package demo;\n\nimport javax.persistence.Entity;\n\n@Entity\nclass A {}\n");
        write("src/main/java/demo/B.java", "package demo;\n\nimport jakarta.persistence.Entity;\n\n@Entity\nclass B {}\n");
        Map<String, String> fqnByFile = query(AnnotationMatch.class, "java", "annotation", "find",
                Map.of("name", "Entity")).stream()
                .collect(Collectors.toMap(m -> m.location().file(), AnnotationMatch::fqn));
        assertEquals(Map.of("src/main/java/demo/A.java", "javax.persistence.Entity", "src/main/java/demo/B.java",
                "jakarta.persistence.Entity"), fqnByFile);
    }

    @Test
    void annotationFqn() throws IOException {
        write(JAVA, """
                package demo;

                import demo.api.Outer;
                import jakarta.persistence.*;

                @jakarta.persistence.Table
                @Column
                @Outer.Inner
                @Local
                class Hello {
                    @Override
                    public String toString() { return ""; }
                }
                """);
        Map<String, String> fqnByName = new java.util.LinkedHashMap<>();
        query(AnnotationMatch.class, "java", "annotation", "find all", Map.of())
                .forEach(m -> fqnByName.put(m.name(), m.fqn()));
        Map<String, String> expected = new java.util.LinkedHashMap<>();
        expected.put("Table", "jakarta.persistence.Table"); // written with its FQN
        expected.put("Column", null); // imported with a wildcard: several packages could match
        expected.put("Inner", "demo.api.Outer.Inner"); // nested in an imported annotation
        expected.put("Local", null); // of the same package, without import
        expected.put("Override", "java.lang.Override"); // java.lang, without import
        assertEquals(expected, fqnByName);
    }

    @Test
    void annotationFqnOfTheQuery() throws IOException {
        // Imported with a wildcard, but the query is a FQN: the filter keeps only the annotations of this type
        write(JAVA, "package demo;\n\nimport jakarta.persistence.*;\n\n@Entity\nclass Hello {}\n");
        List<AnnotationMatch> matches = query(AnnotationMatch.class, "java", "annotation", "find",
                Map.of("name", "jakarta.persistence.Entity"));
        assertEquals(List.of("jakarta.persistence.Entity"), matches.stream().map(AnnotationMatch::fqn).toList());
        assertEquals(JAVA + ":5:1 | @jakarta.persistence.Entity", matches.get(0).toString());
    }

    @Test
    void pomDependency() throws IOException {
        write("pom.xml", """
                <project>
                  <dependencies>
                    <dependency>
                      <groupId>org.springframework.boot</groupId>
                      <artifactId>spring-boot-starter-web</artifactId>
                    </dependency>
                  </dependencies>
                </project>
                """);
        List<DependencyMatch> matches = query(DependencyMatch.class, "pom", "dependency", "find all", Map.of());
        // The block spans several lines: its start and end, without text. The version is not read
        assertEquals(List.of(new DependencyMatch("org.springframework.boot", "spring-boot-starter-web", null,
                new Location("pom.xml", new Position(3, 5), new Position(6, 18)))), matches);
        assertEquals("pom.xml:3:5 | org.springframework.boot:spring-boot-starter-web", matches.get(0).toString());
    }
}
