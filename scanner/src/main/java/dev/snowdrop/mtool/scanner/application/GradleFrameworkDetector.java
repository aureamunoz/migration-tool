package dev.snowdrop.mtool.scanner.application;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.snowdrop.mtool.scanner.maven.FrameworkDetector;

/**
 * Detects the frameworks (spring-boot, spring, quarkus) used by a Gradle project and their version, from the build files
 * at the root of the project: {@code build.gradle(.kts)} and {@code settings.gradle(.kts)} (Groovy or Kotlin DSL).
 * <p>
 * The lines of the build files ({@link GradleBuildFiles}: comments removed, properties resolved) are searched for what
 * the project <b>declares</b>:
 * <ul>
 * <li>a plugin: {@code id 'org.springframework.boot' version '3.5.9'}, {@code id("io.quarkus")},
 * {@code apply plugin: 'org.springframework.boot'}, or its artifact in the {@code buildscript} classpath
 * ({@code org.springframework.boot:spring-boot-gradle-plugin:3.5.9})</li>
 * <li>a BOM: {@code platform(...)}, {@code enforcedPlatform(...)} or {@code mavenBom ...}</li>
 * <li>a dependency: {@code implementation 'org.springframework.boot:spring-boot-starter-web'}</li>
 * </ul>
 * <p>
 * The version of a framework is the version of its first declaration which has one: e.g. the version of the Spring Boot
 * plugin for a project whose dependencies have no version. The versions managed by a BOM cannot be resolved without
 * Gradle, so the version of spring when it is only used through spring-boot is unknown (null).
 * <p>
 * Not supported: the version catalogs ({@code gradle/libs.versions.toml}, {@code alias(libs.plugins...)}) and the build
 * files of the sub-projects.
 */
public final class GradleFrameworkDetector {

    /**
     * A framework detected in the project.
     *
     * @param name the framework: spring-boot, spring or quarkus
     * @param version the version of the framework, null when it cannot be found
     * @param declaration how the framework is declared, e.g. "plugin org.springframework.boot:3.5.9"
     * @param location the file of the declaration, relative to the project, and its line: e.g. "build.gradle:4"
     */
    public record Framework(String name, String version, String declaration, String location) {
    }

    /**
     * A plugin, BOM or dependency declared in a build file.
     *
     * @param kind plugin, BOM or dependency
     * @param id the id of the plugin, or the groupId:artifactId of the BOM, dependency or plugin artifact
     * @param version null when not declared
     */
    private record Declaration(String kind, String id, String version, String location) {

        String describe() {
            return kind + " " + id + (version == null ? "" : ":" + version);
        }
    }

    // id 'x' version 'v' | id "x" version "v" | id("x") version "v" | id("x").version("v")
    private static final Pattern PLUGIN_ID = Pattern.compile(
            "\\bid\\s*\\(?\\s*['\"]([^'\"]+)['\"]\\s*\\)?(?:\\s*\\.?\\s*version\\s*\\(?\\s*['\"]([^'\"]+)['\"])?");
    // id 'x' version 'v' apply false: the plugin is declared, not applied to this project. In the root project of a
    // multi-project build, the sub-projects apply it: as the sub-projects are not read yet, the plugin is detected, and
    // its declaration says "apply false"
    private static final Pattern APPLY_FALSE = Pattern.compile("\\bapply\\s*\\(?\\s*false\\b");
    // apply plugin: 'x' | apply(plugin = "x")
    private static final Pattern APPLY_PLUGIN = Pattern.compile(
            "\\bapply\\s*\\(?\\s*plugin\\s*[:=]\\s*['\"]([^'\"]+)['\"]");
    private static final Pattern STRING = Pattern.compile("['\"]([^'\"]*)['\"]");
    // groupId:artifactId[:version[:classifier]]
    private static final Pattern COORDINATES = Pattern
            .compile("^([\\w.\\-]+):([\\w.\\-]+)(?::([^:@\\s]+))?(?::[^@\\s]*)?(?:@\\w+)?$");

    private final List<Declaration> plugins = new ArrayList<>();
    private final List<Declaration> boms = new ArrayList<>();
    private final List<Declaration> dependencies = new ArrayList<>();

    private GradleFrameworkDetector() {
    }

    /**
     * Reads the build files of the project: no framework is detected when the project has no Gradle build file.
     */
    public static GradleFrameworkDetector read(Path projectDir) {
        GradleFrameworkDetector detector = new GradleFrameworkDetector();
        GradleBuildFiles.read(projectDir).forEach(line -> detector.parse(line.text(), line.location()));
        return detector;
    }

    /**
     * The frameworks detected in the project, in the order of {@link FrameworkDetector#FRAMEWORKS}.
     */
    public List<Framework> detect() {
        List<Framework> frameworks = new ArrayList<>();
        for (String name : FrameworkDetector.FRAMEWORKS) {
            detect(name).ifPresent(frameworks::add);
        }
        return frameworks;
    }

    /**
     * The framework {@code name} if it is detected in the project.
     */
    public Optional<Framework> detect(String name) {
        return switch (name) {
            case FrameworkDetector.SPRING_BOOT -> springBoot();
            case FrameworkDetector.SPRING -> spring();
            case FrameworkDetector.QUARKUS -> quarkus();
            default -> Optional.empty();
        };
    }

    private Optional<Framework> springBoot() {
        return framework(FrameworkDetector.SPRING_BOOT,
                matching(plugins, id -> id.equals("org.springframework.boot")
                        || id.equals("org.springframework.boot:spring-boot-gradle-plugin")),
                matching(boms, id -> id.equals("org.springframework.boot:spring-boot-dependencies")),
                matching(dependencies, id -> id.startsWith("org.springframework.boot:")));
    }

    private Optional<Framework> spring() {
        Optional<Framework> spring = framework(FrameworkDetector.SPRING,
                matching(boms, id -> id.equals("org.springframework:spring-framework-bom")),
                matching(dependencies, id -> id.startsWith("org.springframework:")));
        if (spring.isPresent()) {
            return spring;
        }
        // A Spring Boot application uses the Spring Framework, whose version is managed by Spring Boot: unknown here
        return springBoot().map(sb -> new Framework(FrameworkDetector.SPRING, null,
                "via " + FrameworkDetector.SPRING_BOOT + " (" + sb.declaration() + ")", sb.location()));
    }

    private Optional<Framework> quarkus() {
        return framework(FrameworkDetector.QUARKUS,
                matching(boms, id -> id.equals("io.quarkus.platform:quarkus-bom") || id.equals("io.quarkus:quarkus-bom")),
                matching(plugins, id -> id.equals("io.quarkus") || id.equals("io.quarkus:gradle-application-plugin")),
                matching(dependencies, id -> id.startsWith("io.quarkus:") || id.startsWith("io.quarkus.platform:")));
    }

    /**
     * The framework declared by the first declaration, in the order of the lists, with the first version found.
     */
    @SafeVarargs
    private static Optional<Framework> framework(String name, List<Declaration>... declarations) {
        List<Declaration> all = new ArrayList<>();
        for (List<Declaration> list : declarations) {
            all.addAll(list);
        }
        if (all.isEmpty()) {
            return Optional.empty();
        }
        Declaration first = all.get(0);
        String version = all.stream().map(Declaration::version).filter(Objects::nonNull).findFirst().orElse(null);
        return Optional.of(new Framework(name, version, first.describe(), first.location()));
    }

    private static List<Declaration> matching(List<Declaration> declarations, Predicate<String> id) {
        return declarations.stream().filter(d -> id.test(d.id())).toList();
    }

    private void parse(String resolved, String location) {

        Matcher plugin = PLUGIN_ID.matcher(resolved);
        if (plugin.find()) {
            String kind = APPLY_FALSE.matcher(resolved).find() ? "plugin (apply false)" : "plugin";
            plugins.add(new Declaration(kind, plugin.group(1), resolvedOrNull(plugin.group(2)), location));
            return;
        }
        Matcher apply = APPLY_PLUGIN.matcher(resolved);
        if (apply.find()) {
            plugins.add(new Declaration("plugin", apply.group(1), null, location));
            return;
        }
        Matcher string = STRING.matcher(resolved);
        while (string.find()) {
            Matcher gav = COORDINATES.matcher(string.group(1).trim());
            if (!gav.matches()) {
                continue;
            }
            String id = gav.group(1) + ":" + gav.group(2);
            String version = resolvedOrNull(gav.group(3));
            if (resolved.contains("platform(") || resolved.contains("Platform(") || resolved.contains("mavenBom")) {
                boms.add(new Declaration("BOM", id, version, location));
            } else if (resolved.matches("^\\s*classpath\\b.*")) {
                plugins.add(new Declaration("plugin", id, version, location));
            } else {
                dependencies.add(new Declaration("dependency", id, version, location));
            }
        }
    }

    /**
     * A version which is set and has no unresolved property.
     */
    private static String resolvedOrNull(String version) {
        return version == null || version.isBlank() || version.contains("$") ? null : version.trim();
    }
}
