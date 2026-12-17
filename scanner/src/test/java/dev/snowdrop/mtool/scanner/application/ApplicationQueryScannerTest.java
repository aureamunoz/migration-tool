package dev.snowdrop.mtool.scanner.application;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.match.BuildToolMatch;
import dev.snowdrop.mtool.model.analyze.match.Match;
import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.scanner.ScannerSpiRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Query application.buildtool: the build tool of the project detected from its build files, its version from the wrapper.
 */
class ApplicationQueryScannerTest {

    private static final Query BUILD_TOOL = new Query("application", "buildtool", "find", Map.of());

    @TempDir
    Path app;

    private final ApplicationQueryScanner scanner = new ApplicationQueryScanner();

    private void write(String file, String content) throws IOException {
        Path path = app.resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    private void mavenWrapper(String version) throws IOException {
        write(".mvn/wrapper/maven-wrapper.properties",
                """
                        distributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/%s/apache-maven-%s-bin.zip
                        wrapperUrl=https://repo.maven.apache.org/maven2/org/apache/maven/wrapper/maven-wrapper/3.2.0/maven-wrapper-3.2.0.jar
                        """
                        .formatted(version, version));
    }

    private void gradleWrapper(String distribution) throws IOException {
        // As written by Gradle: the ':' of the URL is escaped
        write("gradle/wrapper/gradle-wrapper.properties", """
                distributionBase=GRADLE_USER_HOME
                distributionPath=wrapper/dists
                distributionUrl=https\\://services.gradle.org/distributions/%s
                zipStoreBase=GRADLE_USER_HOME
                """.formatted(distribution));
    }

    private static BuildToolMatch match(BuildToolMatch.Type type, String version) {
        return new BuildToolMatch(type, version);
    }

    private List<Match> query(Query query) {
        Config config = new Config(app.toString(), null, null, null, false, null, "treesitter", null);
        List<Result> results = scanner.scansCodeFor(config, query);
        results.forEach(r -> {
            assertEquals("application-buildtool", r.id());
            assertEquals("application", r.scannerType());
        });
        // The match is typed: no more parsing of a "Maven:3.9.4" String
        return results.stream().map(r -> assertInstanceOf(Match.class, r.result())).toList();
    }

    @Test
    void mavenWithWrapper() throws IOException {
        write("pom.xml", "<project/>");
        mavenWrapper("3.9.4");
        assertEquals(List.of(match(BuildToolMatch.Type.Maven, "3.9.4")), query(BUILD_TOOL));
        assertEquals(List.of(new BuildToolMatch(BuildToolMatch.Type.Maven, "3.9.4")), BuildToolDetector.detect(app));
    }

    @Test
    void mavenWithoutWrapper() throws IOException {
        write("pom.xml", "<project/>");
        assertEquals(List.of(match(BuildToolMatch.Type.Maven, Match.UNKNOWN)), query(BUILD_TOOL));
        assertEquals(List.of(new BuildToolMatch(BuildToolMatch.Type.Maven, Match.UNKNOWN)), BuildToolDetector.detect(app));
    }

    @Test
    void gradleKotlinDslWithWrapper() throws IOException {
        write("build.gradle.kts", "plugins { java }");
        write("settings.gradle.kts", "rootProject.name = \"app\"");
        gradleWrapper("gradle-8.10.2-bin.zip");
        assertEquals(List.of(match(BuildToolMatch.Type.Gradle, "8.10.2")), query(BUILD_TOOL));
    }

    @Test
    void gradleAllDistribution() throws IOException {
        write("build.gradle", "plugins { id 'java' }");
        gradleWrapper("gradle-8.5-all.zip");
        assertEquals(List.of(match(BuildToolMatch.Type.Gradle, "8.5")), query(BUILD_TOOL));
    }

    @Test
    void gradleMultiProjectWithoutRootBuildFile() throws IOException {
        // The root of a multi-project build may only have the settings file
        write("settings.gradle", "include 'api', 'service'");
        write("api/build.gradle", "plugins { id 'java' }");
        assertEquals(List.of(match(BuildToolMatch.Type.Gradle, Match.UNKNOWN)), query(BUILD_TOOL));
    }

    @Test
    void bothBuildTools() throws IOException {
        // e.g. during a migration: one result per build tool, Maven first
        write("pom.xml", "<project/>");
        write("build.gradle", "plugins { id 'java' }");
        mavenWrapper("3.9.9");
        assertEquals(List.of(match(BuildToolMatch.Type.Maven, "3.9.9"), match(BuildToolMatch.Type.Gradle, Match.UNKNOWN)),
                query(BUILD_TOOL));
    }

    @Test
    void filterByName() throws IOException {
        write("pom.xml", "<project/>");
        write("build.gradle", "plugins { id 'java' }");
        // Case-insensitive
        assertEquals(List.of(match(BuildToolMatch.Type.Gradle, Match.UNKNOWN)),
                query(new Query("application", "buildtool", "find", Map.of("name", "gradle"))));
        assertEquals(List.of(match(BuildToolMatch.Type.Maven, Match.UNKNOWN)),
                query(new Query("application", "buildtool", "find", Map.of("name", "Maven"))));
        assertEquals(List.of(), query(new Query("application", "buildtool", "find", Map.of("name", "bazel"))));
    }

    @Test
    void textForm() {
        // The text form used by the CLI table, as before the typed match
        assertEquals("Maven:3.9.4", match(BuildToolMatch.Type.Maven, "3.9.4").toString());
        assertEquals("Gradle:unknown", match(BuildToolMatch.Type.Gradle, Match.UNKNOWN).toString());
        // A null version is unknown
        assertEquals(match(BuildToolMatch.Type.Gradle, Match.UNKNOWN), match(BuildToolMatch.Type.Gradle, null));
    }

    @Test
    void noBuildFile() throws IOException {
        write("src/main/java/demo/Hello.java", "package demo; public class Hello {}");
        assertEquals(List.of(), query(BUILD_TOOL));
    }

    @Test
    void buildFileInASubFolderOnlyIsNotTheBuildOfTheProject() throws IOException {
        write("api/pom.xml", "<project/>");
        assertEquals(List.of(), query(BUILD_TOOL));
    }

    @Test
    void wrapperWithoutVersion() throws IOException {
        write("pom.xml", "<project/>");
        write(".mvn/wrapper/maven-wrapper.properties", "wrapperVersion=3.3.2\n");
        assertEquals(List.of(match(BuildToolMatch.Type.Maven, Match.UNKNOWN)), query(BUILD_TOOL));
    }

    @Test
    void supports() {
        assertTrue(scanner.supports(BUILD_TOOL));
        assertTrue(scanner.supports(new Query("application", "buildtool", "", Map.of("name", "Maven"))));
        assertFalse(scanner.supports(new Query("pom", "buildtool", "find", Map.of())));
        assertTrue(scanner.supports(new Query("application", "framework", "find", Map.of())));
        assertTrue(scanner.supports(new Query("application", "framework.version", "find", Map.of())));
        assertTrue(scanner.supports(new Query("application", "java.version", "find", Map.of())));
        assertFalse(scanner.supports(new Query("application", "dependency", "find", Map.of())));
    }

    @Test
    void resolvedByTheRegistry() throws IOException {
        // Registered with SPI: chosen for application.buildtool even when another scanner is configured
        write("pom.xml", "<project/>");
        Config config = new Config(app.toString(), null, null, null, false, null, "treesitter", null);
        assertEquals("application", new ScannerSpiRegistry().resolveScannerForQuery(config, BUILD_TOOL).getScannerType());
    }
}
