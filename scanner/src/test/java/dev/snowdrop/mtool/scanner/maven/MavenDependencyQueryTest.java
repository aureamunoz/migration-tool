package dev.snowdrop.mtool.scanner.maven;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.match.DependencyMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.parser.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * Query pom.dependency with the maven scanner: the dependencies of the effective model, their version resolved, and
 * the location of their element (the column after the opening tag, as reported by Maven).
 */
class MavenDependencyQueryTest {

    // The version of the first dependency is a property, the second one is managed
    private static final String POM = """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>com.demo</groupId>
              <artifactId>app</artifactId>
              <version>1.0</version>
              <properties>
                <commons.version>3.17.0</commons.version>
              </properties>
              <dependencyManagement>
                <dependencies>
                  <dependency>
                    <groupId>com.google.guava</groupId>
                    <artifactId>guava</artifactId>
                    <version>33.4.0-jre</version>
                  </dependency>
                </dependencies>
              </dependencyManagement>
              <dependencies>
                <dependency>
                  <groupId>org.apache.commons</groupId>
                  <artifactId>commons-lang3</artifactId>
                  <version>${commons.version}</version>
                </dependency>
                <dependency>
                  <groupId>com.google.guava</groupId>
                  <artifactId>guava</artifactId>
                </dependency>
              </dependencies>
            </project>
            """;

    @TempDir
    Path app;

    private MavenQueryScanner scanner;

    @BeforeEach
    void setUp() throws URISyntaxException, IOException {
        Path repository = Path.of(getClass().getResource("/maven/repository").toURI());
        scanner = new MavenQueryScanner(repository, true);
        Files.writeString(app.resolve("pom.xml"), POM);
    }

    private List<DependencyMatch> query(Map<String, String> keyValues) {
        Config config = new Config(app.toString(), null, null, null, false, null, "maven", null);
        List<Result> results = scanner.scansCodeFor(config, new Query("pom", "dependency", "find", keyValues));
        results.forEach(r -> assertEquals("pom-dependency", r.id()));
        return results.stream().map(r -> assertInstanceOf(DependencyMatch.class, r.result())).toList();
    }

    @Test
    void allDependencies() {
        assertEquals(List.of(
                new DependencyMatch("org.apache.commons", "commons-lang3", "3.17.0", Location.of("pom.xml", 20, 17)),
                new DependencyMatch("com.google.guava", "guava", "33.4.0-jre", Location.of("pom.xml", 25, 17))),
                query(Map.of()));
    }

    @Test
    void byGav() {
        List<DependencyMatch> matches = query(Map.of("gavs", "org.apache.commons:commons-lang3"));
        assertEquals(List.of(
                new DependencyMatch("org.apache.commons", "commons-lang3", "3.17.0", Location.of("pom.xml", 20, 17))),
                matches);
        assertEquals("pom.xml:20:17 | org.apache.commons:commons-lang3:3.17.0", matches.get(0).toString());
    }

    @Test
    void managedVersion() {
        // The version comes from the dependencyManagement of the effective model
        assertEquals("33.4.0-jre", query(Map.of("gavs", "com.google.guava:guava")).get(0).version());
    }

    @Test
    void notFound() {
        assertEquals(List.of(), query(Map.of("gavs", "io.quarkus:quarkus-core")));
    }
}
