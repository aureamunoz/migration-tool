package dev.snowdrop.mtool.scanner.maven;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.match.FrameworkMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.parser.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Queries pom.framework and pom.framework.version of the Maven scanner. The parents and BOMs are resolved offline from
 * the test repository src/test/resources/maven/repository (minimal poms, not the real ones).
 */
public class MavenFrameworkQueryTest {

    @TempDir
    Path app;

    private MavenQueryScanner scanner;

    @BeforeEach
    void setUp() throws URISyntaxException {
        Path repository = Path.of(getClass().getResource("/maven/repository").toURI());
        scanner = new MavenQueryScanner(repository, true);
    }

    private static final String SPRING_BOOT_PARENT = """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <parent>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-starter-parent</artifactId>
                <version>%s</version>
                <relativePath/>
              </parent>
              <groupId>com.todo</groupId>
              <artifactId>app</artifactId>
              <version>0.0.1-SNAPSHOT</version>
              <dependencies>
                <dependency>
                  <groupId>org.springframework.boot</groupId>
                  <artifactId>spring-boot-starter-web</artifactId>
                </dependency>
              </dependencies>
            </project>
            """;

    private static final String SPRING_BOOT_BOM = """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>com.todo</groupId>
              <artifactId>app</artifactId>
              <version>0.0.1-SNAPSHOT</version>
              <properties>
                <spring-boot.version>3.4.1</spring-boot.version>
              </properties>
              <dependencyManagement>
                <dependencies>
                  <dependency>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-dependencies</artifactId>
                    <version>${spring-boot.version}</version>
                    <type>pom</type>
                    <scope>import</scope>
                  </dependency>
                </dependencies>
              </dependencyManagement>
              <dependencies>
                <dependency>
                  <groupId>org.springframework.boot</groupId>
                  <artifactId>spring-boot-starter-web</artifactId>
                </dependency>
              </dependencies>
            </project>
            """;

    private static final String PLAIN_SPRING = """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>com.demo</groupId>
              <artifactId>app</artifactId>
              <version>1.0</version>
              <dependencies>
                <dependency>
                  <groupId>org.springframework</groupId>
                  <artifactId>spring-context</artifactId>
                  <version>6.1.5</version>
                </dependency>
              </dependencies>
            </project>
            """;

    private static final String QUARKUS_BOM = """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>com.demo</groupId>
              <artifactId>app</artifactId>
              <version>1.0</version>
              <properties>
                <quarkus.platform.group-id>io.quarkus.platform</quarkus.platform.group-id>
                <quarkus.platform.version>3.17.5</quarkus.platform.version>
              </properties>
              <dependencyManagement>
                <dependencies>
                  <dependency>
                    <groupId>${quarkus.platform.group-id}</groupId>
                    <artifactId>quarkus-bom</artifactId>
                    <version>${quarkus.platform.version}</version>
                    <type>pom</type>
                    <scope>import</scope>
                  </dependency>
                </dependencies>
              </dependencyManagement>
              <dependencies>
                <dependency>
                  <groupId>io.quarkus</groupId>
                  <artifactId>quarkus-rest</artifactId>
                </dependency>
              </dependencies>
            </project>
            """;

    private static final String NO_FRAMEWORK = """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>com.demo</groupId>
              <artifactId>app</artifactId>
              <version>1.0</version>
              <dependencies>
                <dependency>
                  <groupId>org.apache.commons</groupId>
                  <artifactId>commons-lang3</artifactId>
                  <version>3.17.0</version>
                </dependency>
              </dependencies>
            </project>
            """;

    private List<String> query(String pom, String symbol, Map<String, String> keyValues) throws IOException {
        Files.writeString(app.resolve("pom.xml"), pom);
        Config config = new Config(app.toString(), null, null, null, false, null, "maven", null);
        List<Result> results = scanner.scansCodeFor(config, new Query("pom", symbol, "find", keyValues));
        results.forEach(r -> {
            assertEquals("pom-" + symbol, r.id());
            assertEquals("maven", r.scannerType());
        });
        return results.stream().map(r -> String.valueOf(r.result())).toList();
    }

    /**
     * Position "line:column" (1-based) of the first line of the pom containing the text: the column after the text.
     */
    private static String positionOf(String pom, String text) {
        List<String> lines = pom.lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            int index = lines.get(i).indexOf(text);
            if (index >= 0) {
                // As reported by Maven: the column after the opening tag
                return (i + 1) + ":" + (index + text.length() + 1);
            }
        }
        throw new IllegalArgumentException(text + " not found");
    }

    @Test
    void supportsTheFrameworkQueries() {
        assertTrue(scanner.supports(new Query("pom", "framework", "find", Map.of())));
        assertTrue(scanner.supports(new Query("pom", "framework.version", "find", Map.of())));
        assertTrue(scanner.supports(new Query("pom", "dependency", "", Map.of())));
        assertFalse(scanner.supports(new Query("java", "framework", "find", Map.of())));
    }

    @Test
    void typedMatch() throws IOException {
        Files.writeString(app.resolve("pom.xml"), PLAIN_SPRING);
        Config config = new Config(app.toString(), null, null, null, false, null, "maven", null);
        String[] position = positionOf(PLAIN_SPRING, "<dependency>").split(":");
        Location location = Location.of("pom.xml", Integer.parseInt(position[0]), Integer.parseInt(position[1]));
        String description = "dependency org.springframework:spring-context:6.1.5";

        // framework: no version (left out of the JSON)
        FrameworkMatch framework = assertInstanceOf(FrameworkMatch.class, scanner
                .scansCodeFor(config, new Query("pom", "framework", "find", Map.of())).get(0).result());
        assertEquals(new FrameworkMatch("spring", null, location, description), framework);
        // framework.version: the version
        FrameworkMatch withVersion = assertInstanceOf(FrameworkMatch.class, scanner
                .scansCodeFor(config, new Query("pom", "framework.version", "find", Map.of())).get(0).result());
        assertEquals(new FrameworkMatch("spring", "6.1.5", location, description), withVersion);
    }

    @Test
    void springBootParent() throws IOException {
        String pom = SPRING_BOOT_PARENT.formatted("3.5.3");
        String parent = positionOf(pom, "<parent>");
        String declaration = "parent org.springframework.boot:spring-boot-starter-parent:3.5.3";

        assertEquals(List.of(
                "spring-boot | pom.xml:" + parent + " | " + declaration,
                "spring | pom.xml:" + parent + " | via spring-boot (" + declaration + ")"),
                query(pom, "framework", Map.of()));
        // The versions are managed by the parent: spring-boot and spring-core of the effective model
        assertEquals(List.of(
                "spring-boot:3.5.3 | pom.xml:" + parent + " | " + declaration,
                "spring:6.2.8 | pom.xml:" + parent + " | via spring-boot (" + declaration + ")"),
                query(pom, "framework.version", Map.of()));
    }

    @Test
    void springBootDependenciesAsParent() throws IOException {
        // spring-boot-dependencies used as the parent (instead of spring-boot-starter-parent) and no Spring Boot
        // dependency or plugin, e.g. an aggregator pom: detected from the parent only
        String pom = """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-dependencies</artifactId>
                    <version>3.4.1</version>
                    <relativePath/>
                  </parent>
                  <groupId>com.todo</groupId>
                  <artifactId>aggregator</artifactId>
                  <version>0.0.1-SNAPSHOT</version>
                  <packaging>pom</packaging>
                </project>
                """;
        String parent = positionOf(pom, "<parent>");
        String declaration = "parent org.springframework.boot:spring-boot-dependencies:3.4.1";
        assertEquals(List.of(
                "spring-boot:3.4.1 | pom.xml:" + parent + " | " + declaration,
                "spring:6.2.1 | pom.xml:" + parent + " | via spring-boot (" + declaration + ")"),
                query(pom, "framework.version", Map.of()));
    }

    @Test
    void springBootBomWithProperty() throws IOException {
        String bom = positionOf(SPRING_BOOT_BOM, "<dependency>");
        assertEquals(List.of(
                "spring-boot:3.4.1 | pom.xml:" + bom + " | BOM org.springframework.boot:spring-boot-dependencies:3.4.1",
                "spring:6.2.1 | pom.xml:" + bom
                        + " | via spring-boot (BOM org.springframework.boot:spring-boot-dependencies:3.4.1)"),
                query(SPRING_BOOT_BOM, "framework.version", Map.of()));
    }

    @Test
    void plainSpring() throws IOException {
        String dependency = positionOf(PLAIN_SPRING, "<dependency>");
        assertEquals(List.of("spring:6.1.5 | pom.xml:" + dependency
                + " | dependency org.springframework:spring-context:6.1.5"),
                query(PLAIN_SPRING, "framework.version", Map.of()));
    }

    @Test
    void quarkusBomWithProperties() throws IOException {
        String bom = positionOf(QUARKUS_BOM, "<dependency>");
        assertEquals(List.of("quarkus:3.17.5 | pom.xml:" + bom + " | BOM io.quarkus.platform:quarkus-bom:3.17.5"),
                query(QUARKUS_BOM, "framework.version", Map.of()));
        assertEquals(List.of("quarkus | pom.xml:" + bom + " | BOM io.quarkus.platform:quarkus-bom:3.17.5"),
                query(QUARKUS_BOM, "framework", Map.of()));
    }

    @Test
    void parentNotInTheRepositoryVersionReadFromThePom() throws IOException {
        // Offline and the parent 3.9.9 is not in the test repository: no effective model, the version of spring-boot
        // is read from the parent of the pom.xml, the version of spring is unknown
        String pom = SPRING_BOOT_PARENT.formatted("3.9.9");
        String parent = positionOf(pom, "<parent>");
        String declaration = "parent org.springframework.boot:spring-boot-starter-parent:3.9.9";
        assertEquals(List.of(
                "spring-boot:3.9.9 | pom.xml:" + parent + " | " + declaration,
                "spring:unknown | pom.xml:" + parent + " | via spring-boot (" + declaration + ")"),
                query(pom, "framework.version", Map.of()));
    }

    @Test
    void propertyDefinedOutsideThePomAndNoEffectiveModel() throws IOException {
        // The property spring-boot.version is defined by the corporate parent, which is not in the test repository:
        // offline, the effective model cannot be built and the property cannot be resolved from the pom.xml
        String pom = """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>com.corp</groupId>
                    <artifactId>corp-parent</artifactId>
                    <version>1.0</version>
                    <relativePath/>
                  </parent>
                  <artifactId>app</artifactId>
                  <dependencyManagement>
                    <dependencies>
                      <dependency>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-dependencies</artifactId>
                        <version>${spring-boot.version}</version>
                        <type>pom</type>
                        <scope>import</scope>
                      </dependency>
                    </dependencies>
                  </dependencyManagement>
                </project>
                """;
        String bom = positionOf(pom, "<dependency>");
        String declaration = "BOM org.springframework.boot:spring-boot-dependencies:${spring-boot.version}";
        // The version is unknown, the declaration keeps the unresolved property to show why
        assertEquals(List.of(
                "spring-boot:unknown | pom.xml:" + bom + " | " + declaration,
                "spring:unknown | pom.xml:" + bom + " | via spring-boot (" + declaration + ")"),
                query(pom, "framework.version", Map.of()));
    }

    @Test
    void revisionPropertyNotDefined() throws IOException {
        // ${revision} is usually set on the command line (CI friendly versions): not defined in the pom.xml, the
        // effective model cannot be built and the version is unknown
        String pom = QUARKUS_BOM.replace("<version>${quarkus.platform.version}</version>", "<version>${revision}</version>");
        String bom = positionOf(pom, "<dependency>");
        assertEquals(List.of("quarkus:unknown | pom.xml:" + bom + " | BOM io.quarkus.platform:quarkus-bom:${revision}"),
                query(pom, "framework.version", Map.of()));
    }

    @Test
    void noFramework() throws IOException {
        assertEquals(List.of(), query(NO_FRAMEWORK, "framework", Map.of()));
        assertEquals(List.of(), query(NO_FRAMEWORK, "framework.version", Map.of()));
    }

    @Test
    void filterByName() throws IOException {
        String pom = SPRING_BOOT_PARENT.formatted("3.5.3");
        String parent = positionOf(pom, "<parent>");
        assertEquals(List.of("spring-boot:3.5.3 | pom.xml:" + parent
                + " | parent org.springframework.boot:spring-boot-starter-parent:3.5.3"),
                query(pom, "framework.version", Map.of("name", "spring-boot")));
        // Case-insensitive
        assertEquals(1, query(pom, "framework", Map.of("name", "Spring")).size());
        // Not used by the project, or unknown framework: no result
        assertEquals(List.of(), query(pom, "framework", Map.of("name", "quarkus")));
        assertEquals(List.of(), query(pom, "framework.version", Map.of("name", "micronaut")));
    }

    @Test
    void noPom() {
        Config config = new Config(app.toString(), null, null, null, false, null, "maven", null);
        assertEquals(List.of(), scanner.scansCodeFor(config, new Query("pom", "framework", "find", Map.of())));
    }
}
