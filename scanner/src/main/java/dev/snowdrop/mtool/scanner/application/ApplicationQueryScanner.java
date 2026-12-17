package dev.snowdrop.mtool.scanner.application;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.ScannerType;
import dev.snowdrop.mtool.model.analyze.match.BuildToolMatch;
import dev.snowdrop.mtool.model.analyze.match.FrameworkMatch;
import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.scanner.QueryScanner;
import dev.snowdrop.mtool.scanner.maven.FrameworkDetector;
import dev.snowdrop.mtool.scanner.maven.JavaVersionDetector;
import dev.snowdrop.mtool.scanner.maven.MavenQueryScanner;
import dev.snowdrop.mtool.model.analyze.match.JavaVersionMatch;
import org.jboss.logging.Logger;

/**
 * Scanner of the facts about the application, whatever its build file: the queries {@code application.<symbol>}.
 * <ul>
 * <li>{@code find application.buildtool}: the build tool(s) of the project as a {@link BuildToolMatch}, e.g.
 * {@code Maven:3.9.4} ({@code Maven:unknown} without wrapper), see {@link BuildToolDetector}. Filter by name, case-insensitive:
 * {@code find application.buildtool is 'Maven'}</li>
 * <li>{@code find application.framework}: the frameworks (spring-boot, spring, quarkus) used by the project and where
 * they are declared, e.g. {@code spring-boot | build.gradle:4 | plugin org.springframework.boot:3.5.9}</li>
 * <li>{@code find application.framework.version}: the same with their version, e.g.
 * {@code spring-boot:3.5.9 | build.gradle:4 | plugin org.springframework.boot:3.5.9}</li>
 * <li>{@code find application.java.version}: the Java level the project compiles for, e.g.
 * {@code 21 | pom.xml:20 | property maven.compiler.release=${java.version} → java.version=21}, {@code unknown} when
 * the build file does not declare it. Filter by level: {@code find application.java.version is '21'}</li>
 * </ul>
 * The frameworks and the Java level are detected according to the build tool: the pom.xml for Maven (same results as
 * {@code pom.framework} / {@code pom.java.version}, see {@link FrameworkDetector}, {@link JavaVersionDetector}), the
 * build files for Gradle, see {@link GradleFrameworkDetector}, {@link GradleJavaVersionDetector}.
 * A project with both build tools has the results of both. Filter by framework: {@code find application.framework is
 * 'spring-boot'}.
 */
public class ApplicationQueryScanner implements QueryScanner {

    private static final Logger logger = Logger.getLogger(ApplicationQueryScanner.class);

    static final String APPLICATION = "application";
    static final String BUILD_TOOL = "buildtool";
    static final String FRAMEWORK = "framework";
    static final String FRAMEWORK_VERSION = "framework.version";
    static final String JAVA_VERSION = "java.version";

    private final MavenQueryScanner mavenScanner;

    public ApplicationQueryScanner() {
        this(new MavenQueryScanner());
    }

    /**
     * @param mavenScanner the scanner of the pom.xml used to detect the frameworks of a Maven project
     */
    public ApplicationQueryScanner(MavenQueryScanner mavenScanner) {
        this.mavenScanner = mavenScanner;
    }

    @Override
    public String getScannerType() {
        return ScannerType.APPLICATION.label();
    }

    @Override
    public boolean supports(Query query) {
        return APPLICATION.equals(query.fileType()) && (BUILD_TOOL.equals(query.symbol())
                || FRAMEWORK.equals(query.symbol()) || FRAMEWORK_VERSION.equals(query.symbol())
                || JAVA_VERSION.equals(query.symbol()));
    }

    @Override
    public List<Result> scansCodeFor(Config config, Query query) {
        if (!supports(query)) {
            return List.of();
        }
        return switch (query.symbol()) {
            case BUILD_TOOL -> buildTools(config, query);
            case JAVA_VERSION -> javaVersions(config, query);
            default -> frameworks(config, query);
        };
    }

    private List<Result> buildTools(Config config, Query query) {
        String name = query.keyValues().get("name");
        List<Result> results = new ArrayList<>();
        for (BuildToolMatch buildTool : BuildToolDetector.detect(Path.of(config.appPath()))) {
            if (name != null && !name.isBlank() && !buildTool.name().name().equalsIgnoreCase(name.trim())) {
                continue;
            }
            results.add(new Result(query.fileType() + "-" + query.symbol(), getScannerType(), buildTool));
        }
        logger.infof("Found %d build tool(s) in %s", results.size(), config.appPath());
        return results;
    }

    private List<Result> javaVersions(Config config, Query query) {
        String id = query.fileType() + "-" + query.symbol();
        String expected = query.keyValues().get("version");
        List<Result> results = new ArrayList<>();
        for (BuildToolMatch buildTool : BuildToolDetector.detect(Path.of(config.appPath()))) {
            switch (buildTool.name()) {
                case Maven -> {
                    // Same query on the pom.xml
                    Query pomQuery = new Query("pom", query.symbol(), query.operation(), query.keyValues());
                    mavenScanner.scansCodeFor(config, pomQuery)
                            .forEach(r -> results.add(new Result(id, getScannerType(), r.result())));
                }
                case Gradle -> {
                    JavaVersionMatch javaVersion = GradleJavaVersionDetector.detect(Path.of(config.appPath()));
                    String version = javaVersion.version();
                    if (expected == null || expected.isBlank() || version.equals(JavaVersionMatch.normalize(expected))) {
                        results.add(new Result(id, getScannerType(), javaVersion));
                    }
                }
            }
        }
        logger.infof("Found %d Java level(s) in %s", results.size(), config.appPath());
        return results;
    }

    private List<Result> frameworks(Config config, Query query) {
        String id = query.fileType() + "-" + query.symbol();
        String name = query.keyValues().get("name");
        String framework = name == null || name.isBlank() ? null : name.trim().toLowerCase();
        if (framework != null && !FrameworkDetector.FRAMEWORKS.contains(framework)) {
            logger.warnf("Unknown framework '%s': use one of %s", name, FrameworkDetector.FRAMEWORKS);
            return List.of();
        }

        List<Result> results = new ArrayList<>();
        for (BuildToolMatch buildTool : BuildToolDetector.detect(Path.of(config.appPath()))) {
            switch (buildTool.name()) {
                case Maven -> {
                    // Same query on the pom.xml
                    Query pomQuery = new Query("pom", query.symbol(), query.operation(), query.keyValues());
                    mavenScanner.scansCodeFor(config, pomQuery)
                            .forEach(r -> results.add(new Result(id, getScannerType(), r.result())));
                }
                case Gradle -> {
                    GradleFrameworkDetector detector = GradleFrameworkDetector.read(Path.of(config.appPath()));
                    List<FrameworkMatch> frameworks = framework == null ? detector.detect()
                            : detector.detect(framework).map(List::of).orElse(List.of());
                    boolean withVersion = FRAMEWORK_VERSION.equals(query.symbol());
                    for (FrameworkMatch f : frameworks) {
                        results.add(new Result(id, getScannerType(), FrameworkDetector.forQuery(f, withVersion)));
                    }
                }
            }
        }
        logger.infof("Found %d framework(s) in %s", results.size(), config.appPath());
        return results;
    }

    @Deprecated
    @Override
    public List<Result> executeQueries(Config config, Set<Query> queries) {
        return queries.stream().flatMap(q -> scansCodeFor(config, q).stream()).toList();
    }
}
