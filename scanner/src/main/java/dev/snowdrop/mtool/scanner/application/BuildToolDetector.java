package dev.snowdrop.mtool.scanner.application;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.snowdrop.mtool.model.analyze.match.BuildToolMatch;
import org.jboss.logging.Logger;

/**
 * Detects the build tool(s) of a project from the build files at its root:
 * <ul>
 * <li>Maven: {@code pom.xml}. Version from {@code .mvn/wrapper/maven-wrapper.properties}</li>
 * <li>Gradle: {@code build.gradle(.kts)} or {@code settings.gradle(.kts)}: a multi-project build may have no root
 * {@code build.gradle}, and an old single project no {@code settings.gradle}. Version from
 * {@code gradle/wrapper/gradle-wrapper.properties}</li>
 * </ul>
 * The version is the one of the {@code distributionUrl} of the wrapper, null when the project has no wrapper. A project
 * with the build files of both build tools (e.g. during a migration) has both.
 */
public final class BuildToolDetector {

    private static final Logger logger = Logger.getLogger(BuildToolDetector.class);

    private static final List<String> MAVEN_FILES = List.of("pom.xml");
    private static final List<String> GRADLE_FILES = List.of("build.gradle", "build.gradle.kts", "settings.gradle",
            "settings.gradle.kts");

    static final Path MAVEN_WRAPPER = Path.of(".mvn", "wrapper", "maven-wrapper.properties");
    static final Path GRADLE_WRAPPER = Path.of("gradle", "wrapper", "gradle-wrapper.properties");

    // e.g. .../org/apache/maven/apache-maven/3.9.4/apache-maven-3.9.4-bin.zip
    private static final Pattern MAVEN_DISTRIBUTION = Pattern.compile("apache-maven-([^/]+?)-bin\\.(zip|tar\\.gz)$");
    // e.g. https\://services.gradle.org/distributions/gradle-8.10.2-bin.zip (or -all.zip)
    private static final Pattern GRADLE_DISTRIBUTION = Pattern.compile("gradle-([^/]+?)-(bin|all)\\.zip$");

    private BuildToolDetector() {
    }

    /**
     * The build tools of the project, Maven first: empty when the project has no build file.
     */
    public static List<BuildToolMatch> detect(Path projectDir) {
        List<BuildToolMatch> buildTools = new ArrayList<>();
        if (anyExists(projectDir, MAVEN_FILES)) {
            buildTools.add(new BuildToolMatch(BuildToolMatch.Type.Maven,
                    wrapperVersion(projectDir.resolve(MAVEN_WRAPPER), MAVEN_DISTRIBUTION)));
        }
        if (anyExists(projectDir, GRADLE_FILES)) {
            buildTools.add(new BuildToolMatch(BuildToolMatch.Type.Gradle,
                    wrapperVersion(projectDir.resolve(GRADLE_WRAPPER), GRADLE_DISTRIBUTION)));
        }
        return buildTools;
    }

    private static boolean anyExists(Path projectDir, List<String> files) {
        return files.stream().anyMatch(f -> Files.isRegularFile(projectDir.resolve(f)));
    }

    /**
     * The version of the distribution of the wrapper, null when there is no wrapper or its distributionUrl has no
     * version.
     */
    static String wrapperVersion(Path wrapperProperties, Pattern distribution) {
        if (!Files.isRegularFile(wrapperProperties)) {
            return null;
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(wrapperProperties)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException e) {
            logger.warnf("Cannot read the wrapper properties %s: %s", wrapperProperties, e.getMessage());
            return null;
        }
        String url = properties.getProperty("distributionUrl");
        if (url == null) {
            return null;
        }
        Matcher matcher = distribution.matcher(url.trim());
        return matcher.find() ? matcher.group(1) : null;
    }
}
