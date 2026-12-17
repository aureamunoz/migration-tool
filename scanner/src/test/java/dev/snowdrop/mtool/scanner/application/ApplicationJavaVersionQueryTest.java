package dev.snowdrop.mtool.scanner.application;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.match.JavaVersionMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.analyze.match.Match;
import dev.snowdrop.mtool.model.analyze.match.Position;
import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.scanner.ScannerSpiRegistry;
import dev.snowdrop.mtool.scanner.maven.MavenQueryScanner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Query application.java.version: the Java level the project compiles for, read from the pom.xml (Maven) or the build
 * files (Gradle). The parents of the Maven projects are resolved offline from the test repository
 * src/test/resources/maven/repository.
 */
class ApplicationJavaVersionQueryTest {

    private static final Query JAVA_VERSION = new Query("application", "java.version", "find", Map.of());

    @TempDir
    Path app;

    private ApplicationQueryScanner scanner;

    @BeforeEach
    void setUp() throws URISyntaxException {
        Path repository = Path.of(getClass().getResource("/maven/repository").toURI());
        scanner = new ApplicationQueryScanner(new MavenQueryScanner(repository, true));
    }

    private void write(String file, String content) throws IOException {
        Path path = app.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    private List<String> query(Query query) {
        Config config = new Config(app.toString(), null, null, null, false, null, "treesitter", null);
        List<Result> results = scanner.scansCodeFor(config, query);
        results.forEach(r -> {
            assertEquals("application-java.version", r.id());
            assertEquals("application", r.scannerType());
        });
        // The match is typed, the strings below are its toString()
        return results.stream().map(r -> assertInstanceOf(JavaVersionMatch.class, r.result()).toString()).toList();
    }

    private static Query version(String version) {
        return new Query("application", "java.version", "find", Map.of("version", version));
    }

    private static String pom(String content) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>com.todo</groupId>
                  <artifactId>app</artifactId>
                  <version>0.0.1-SNAPSHOT</version>
                %s</project>
                """.formatted(content);
    }

    // Maven

    @Test
    void mavenSpringBootParent() throws IOException {
        // The parent defines maven.compiler.release=${java.version}, the project java.version=21
        write("pom.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.5.3</version>
                    <relativePath/>
                  </parent>
                  <artifactId>app</artifactId>
                  <properties>
                    <java.version>21</java.version>
                  </properties>
                </project>
                """);
        assertEquals(List.of("21 | pom.xml:12:19 | property maven.compiler.release=${java.version} → java.version=21"),
                query(JAVA_VERSION));
    }

    @Test
    void mavenSpringBootParentDefault() throws IOException {
        // The project does not override java.version: the value and the location of the parent
        write("pom.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.5.3</version>
                    <relativePath/>
                  </parent>
                  <artifactId>app</artifactId>
                </project>
                """);
        assertEquals(List.of("17 | spring-boot-starter-parent-3.5.3.pom:11:19 | property maven.compiler.release=${java.version}"
                + " → java.version=17"), query(JAVA_VERSION));
    }

    @Test
    void mavenParentNotAvailableOffline() throws IOException {
        // The effective model cannot be built: the value is read from the pom.xml of the project
        write("pom.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.acme</groupId>
                    <artifactId>missing-parent</artifactId>
                    <version>1.0</version>
                    <relativePath/>
                  </parent>
                  <artifactId>app</artifactId>
                  <properties>
                    <maven.compiler.release>17</maven.compiler.release>
                  </properties>
                </project>
                """);
        assertEquals(List.of("17 | pom.xml:12:29 | property maven.compiler.release=17"), query(JAVA_VERSION));
    }

    @Test
    void mavenReleaseTakesPrecedenceOverSourceAndTarget() throws IOException {
        write("pom.xml", pom("""
                  <properties>
                    <maven.compiler.source>11</maven.compiler.source>
                    <maven.compiler.target>11</maven.compiler.target>
                    <maven.compiler.release>21</maven.compiler.release>
                  </properties>
                """));
        assertEquals(List.of("21 | pom.xml:10:29 | property maven.compiler.release=21"), query(JAVA_VERSION));
    }

    @Test
    void mavenCompilerPluginRelease() throws IOException {
        write("pom.xml", pom("""
                  <properties>
                    <maven.compiler.source>11</maven.compiler.source>
                  </properties>
                  <build>
                    <plugins>
                      <plugin>
                        <groupId>org.apache.maven.plugins</groupId>
                        <artifactId>maven-compiler-plugin</artifactId>
                        <configuration>
                          <release>17</release>
                        </configuration>
                      </plugin>
                    </plugins>
                  </build>
                """));
        assertEquals(List.of("17 | pom.xml:16:20 | maven-compiler-plugin <release>17</release>"), query(JAVA_VERSION));
    }

    @Test
    void mavenCompilerPluginSourceInPluginManagement() throws IOException {
        // The old "1.8" form is reported as 8
        write("pom.xml", pom("""
                  <build>
                    <pluginManagement>
                      <plugins>
                        <plugin>
                          <artifactId>maven-compiler-plugin</artifactId>
                          <configuration>
                            <source>1.8</source>
                            <target>1.8</target>
                          </configuration>
                        </plugin>
                      </plugins>
                    </pluginManagement>
                  </build>
                """));
        assertEquals(List.of("8 | pom.xml:13:21 | maven-compiler-plugin <source>1.8</source>"), query(JAVA_VERSION));
    }

    @Test
    void mavenSourceProperty() throws IOException {
        write("pom.xml", pom("""
                  <properties>
                    <java.version>11</java.version>
                    <maven.compiler.source>${java.version}</maven.compiler.source>
                    <maven.compiler.target>${java.version}</maven.compiler.target>
                  </properties>
                """));
        assertEquals(List.of("11 | pom.xml:8:19 | property maven.compiler.source=${java.version} → java.version=11"),
                query(JAVA_VERSION));
    }

    @Test
    void mavenNotSet() throws IOException {
        write("pom.xml", pom(""));
        assertEquals(List.of("unknown | pom.xml | not set (Maven default)"), query(JAVA_VERSION));
    }

    @Test
    void mavenFilterByVersion() throws IOException {
        write("pom.xml", pom("""
                  <properties>
                    <maven.compiler.release>21</maven.compiler.release>
                  </properties>
                """));
        assertEquals(1, query(version("21")).size());
        assertEquals(List.of(), query(version("17")));
    }

    // Gradle

    @Test
    void gradleToolchain() throws IOException {
        // spring-petclinic
        write("build.gradle", """
                plugins {
                  id 'java'
                  id 'org.springframework.boot' version '3.5.9'
                }

                java {
                  toolchain {
                    languageVersion = JavaLanguageVersion.of(17)
                  }
                }
                """);
        assertEquals(List.of("17 | build.gradle:8 | JavaLanguageVersion.of(17)"), query(JAVA_VERSION));
    }

    @Test
    void gradleKotlinJvmToolchain() throws IOException {
        write("build.gradle.kts", """
                plugins {
                    kotlin("jvm") version "2.1.0"
                }
                kotlin {
                    jvmToolchain(21)
                }
                """);
        assertEquals(List.of("21 | build.gradle.kts:5 | jvmToolchain(21)"), query(JAVA_VERSION));
    }

    @Test
    void gradleReleaseTakesPrecedenceOverToolchain() throws IOException {
        write("build.gradle.kts", """
                java {
                    toolchain {
                        languageVersion.set(JavaLanguageVersion.of(21))
                    }
                }
                tasks.withType<JavaCompile> {
                    options.release.set(17)
                }
                """);
        assertEquals(List.of("17 | build.gradle.kts:7 | options.release.set(17"), query(JAVA_VERSION));
    }

    @Test
    void gradleSourceCompatibility() throws IOException {
        write("build.gradle", """
                java {
                    sourceCompatibility = JavaVersion.VERSION_11
                    targetCompatibility = JavaVersion.VERSION_11
                }
                """);
        assertEquals(List.of("11 | build.gradle:2 | sourceCompatibility = JavaVersion.VERSION_11"), query(JAVA_VERSION));
    }

    @Test
    void gradleCompatibilityForms() throws IOException {
        write("build.gradle", "sourceCompatibility = '1.8'\n");
        assertEquals(List.of("8 | build.gradle:1 | sourceCompatibility = '1.8'"), query(JAVA_VERSION));
        write("build.gradle", "java.sourceCompatibility = JavaVersion.VERSION_1_8\n");
        assertEquals(List.of("8 | build.gradle:1 | sourceCompatibility = JavaVersion.VERSION_1_8"), query(JAVA_VERSION));
        write("build.gradle", "targetCompatibility = JavaVersion.toVersion('17')\n");
        assertEquals(List.of("17 | build.gradle:1 | targetCompatibility = JavaVersion.toVersion('17')"),
                query(JAVA_VERSION));
    }

    @Test
    void gradleVersionFromProperty() throws IOException {
        write("build.gradle", """
                java {
                    toolchain {
                        languageVersion = JavaLanguageVersion.of(javaVersion)
                    }
                }
                sourceCompatibility = "${javaVersion}"
                """);
        write("gradle.properties", "javaVersion=21\n");
        // The toolchain uses a variable (not a ${...} property): the sourceCompatibility property is resolved
        assertEquals(List.of("21 | build.gradle:6 | sourceCompatibility = \"21\""), query(JAVA_VERSION));
    }

    @Test
    void gradleNotSet() throws IOException {
        write("build.gradle", "plugins { id 'java' }\n");
        assertEquals(List.of("unknown | build.gradle | not set (Gradle default: the JDK running Gradle)"),
                query(JAVA_VERSION));
    }

    @Test
    void gradleSettingsOnly() throws IOException {
        write("settings.gradle", "include 'api'\n");
        assertEquals(List.of("unknown | settings.gradle | not set (Gradle default: the JDK running Gradle)"),
                query(JAVA_VERSION));
    }

    // Both

    @Test
    void bothBuildTools() throws IOException {
        // One result per build tool, Maven first
        write("pom.xml", pom("""
                  <properties>
                    <maven.compiler.release>21</maven.compiler.release>
                  </properties>
                """));
        write("build.gradle", "java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }\n");
        assertEquals(List.of(
                "21 | pom.xml:8:29 | property maven.compiler.release=21",
                "17 | build.gradle:1 | JavaLanguageVersion.of(17)"), query(JAVA_VERSION));
        assertEquals(List.of("17 | build.gradle:1 | JavaLanguageVersion.of(17)"), query(version("17")));
    }

    @Test
    void noBuildFile() {
        assertEquals(List.of(), query(JAVA_VERSION));
    }

    @Test
    void resolvedByTheRegistry() throws IOException {
        write("build.gradle", "plugins { id 'java' }\n");
        Config config = new Config(app.toString(), null, null, null, false, null, "treesitter", null);
        assertEquals("application",
                new ScannerSpiRegistry().resolveScannerForQuery(config, JAVA_VERSION).getScannerType());
        assertTrue(scanner.supports(version("21")));
    }

    @Test
    void typedLocation() throws IOException {
        // Maven: the line and the column of the value (the column after the opening tag), the description apart
        write("pom.xml", pom("""
                  <properties>
                    <maven.compiler.release>21</maven.compiler.release>
                  </properties>
                """));
        JavaVersionMatch maven = assertInstanceOf(JavaVersionMatch.class,
                scanner.scansCodeFor(config(), JAVA_VERSION).get(0).result());
        assertEquals("21", maven.version());
        assertEquals(new Location("pom.xml", new Position(8, 29), null), maven.location());
        assertEquals("property maven.compiler.release=21", maven.description());
    }

    @Test
    void typedLocationGradle() throws IOException {
        // Gradle: the line only; the file only when not set
        write("build.gradle", "java {\n  toolchain.languageVersion = JavaLanguageVersion.of(17)\n}\n");
        JavaVersionMatch set = assertInstanceOf(JavaVersionMatch.class,
                scanner.scansCodeFor(config(), JAVA_VERSION).get(0).result());
        assertEquals(Location.of("build.gradle", 2), set.location());
        write("build.gradle", "plugins { id 'java' }\n");
        JavaVersionMatch notSet = assertInstanceOf(JavaVersionMatch.class,
                scanner.scansCodeFor(config(), JAVA_VERSION).get(0).result());
        assertEquals(Location.of("build.gradle"), notSet.location());
        assertEquals(Match.UNKNOWN, notSet.version());
    }

    private Config config() {
        return new Config(app.toString(), null, null, null, false, null, "treesitter", null);
    }

    @Test
    void normalize() {
        assertEquals("8", JavaVersionMatch.normalize("1.8"));
        assertEquals("8", JavaVersionMatch.normalize("1_8"));
        assertEquals("17", JavaVersionMatch.normalize(" 17 "));
        assertNull(JavaVersionMatch.normalize(null));
    }

    @Test
    void mavenCompilerPluginReleaseOverridesTheProperty() throws IOException {
        // The parent sets maven.compiler.release=${java.version}=17, the <release> of the plugin wins
        write("pom.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.5.3</version>
                    <relativePath/>
                  </parent>
                  <groupId>com.todo</groupId>
                  <artifactId>app</artifactId>
                  <version>0.0.1-SNAPSHOT</version>
                  <build>
                    <plugins>
                      <plugin>
                        <groupId>org.apache.maven.plugins</groupId>
                        <artifactId>maven-compiler-plugin</artifactId>
                        <configuration>
                          <release>21</release>
                        </configuration>
                      </plugin>
                    </plugins>
                  </build>
                </project>
                """);
        List<String> results = query(JAVA_VERSION);
        assertEquals(1, results.size(), results.toString());
        assertTrue(results.get(0).startsWith("21 | pom.xml:"), results.toString());
    }
}
