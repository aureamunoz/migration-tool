package dev.snowdrop.mtool.scanner.application;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.snowdrop.mtool.scanner.maven.FrameworkDetector;
import org.jboss.logging.Logger;

/**
 * Detects the frameworks (spring-boot, spring, quarkus) used by a Gradle project and their version, from the build files
 * at the root of the project: {@code build.gradle(.kts)} and {@code settings.gradle(.kts)} (Groovy or Kotlin DSL).
 * <p>
 * The build files are code which cannot be evaluated without Gradle: they are read line by line, as text, to find what
 * the project <b>declares</b>:
 * <ul>
 * <li>a plugin: {@code id 'org.springframework.boot' version '3.5.9'}, {@code id("io.quarkus")},
 * {@code apply plugin: 'org.springframework.boot'}, or its artifact in the {@code buildscript} classpath
 * ({@code org.springframework.boot:spring-boot-gradle-plugin:3.5.9})</li>
 * <li>a BOM: {@code platform(...)}, {@code enforcedPlatform(...)} or {@code mavenBom ...}</li>
 * <li>a dependency: {@code implementation 'org.springframework.boot:spring-boot-starter-web'}</li>
 * </ul>
 * The properties {@code ${name}} / {@code $name} are resolved from {@code gradle.properties} and from the simple
 * definitions of the build files ({@code ext.name = '1.0'}, {@code extra["name"] = "1.0"}, {@code def name = '1.0'},
 * {@code val name = "1.0"}).
 * <p>
 * The version of a framework is the version of its first declaration which has one: e.g. the version of the Spring Boot
 * plugin for a project whose dependencies have no version. The versions managed by a BOM cannot be resolved without
 * Gradle, so the version of spring when it is only used through spring-boot is unknown (null).
 * <p>
 * Not supported: the version catalogs ({@code gradle/libs.versions.toml}, {@code alias(libs.plugins...)}) and the build
 * files of the sub-projects.
 */
public final class GradleFrameworkDetector {

    private static final Logger logger = Logger.getLogger(GradleFrameworkDetector.class);

    static final List<String> BUILD_FILES = List.of("build.gradle", "build.gradle.kts");
    static final List<String> SETTINGS_FILES = List.of("settings.gradle", "settings.gradle.kts");
    static final String GRADLE_PROPERTIES = "gradle.properties";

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
    // apply plugin: 'x' | apply(plugin = "x")
    private static final Pattern APPLY_PLUGIN = Pattern.compile(
            "\\bapply\\s*\\(?\\s*plugin\\s*[:=]\\s*['\"]([^'\"]+)['\"]");
    private static final Pattern STRING = Pattern.compile("['\"]([^'\"]*)['\"]");
    // groupId:artifactId[:version[:classifier]]
    private static final Pattern COORDINATES = Pattern
            .compile("^([\\w.\\-]+):([\\w.\\-]+)(?::([^:@\\s]+))?(?::[^@\\s]*)?(?:@\\w+)?$");
    // ext.name = 'v' | ext['name'] = 'v' | extra["name"] = "v" | def name = 'v' | val name = "v" | set("name", "v")
    private static final Pattern PROPERTY_DEFINITION = Pattern.compile(
            "^\\s*(?:ext\\.|ext\\[\\s*['\"]|extra\\[\\s*['\"]|project\\.ext\\.|def\\s+|val\\s+|var\\s+)([\\w.]+)['\"]?\\]?\\s*(?::\\s*String\\s*)?=\\s*['\"]([^'\"$]+)['\"]");
    private static final Pattern PROPERTY_SET = Pattern
            .compile("\\bset\\s*\\(\\s*['\"]([\\w.]+)['\"]\\s*,\\s*['\"]([^'\"$]+)['\"]");
    // ${name}, ${project.name}, $name
    private static final Pattern PROPERTY_REFERENCE = Pattern.compile("\\$\\{(?:project\\.)?([\\w.]+)}|\\$([A-Za-z_]\\w*)");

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
        List<Path> files = new ArrayList<>();
        BUILD_FILES.stream().map(projectDir::resolve).filter(Files::isRegularFile).forEach(files::add);
        SETTINGS_FILES.stream().map(projectDir::resolve).filter(Files::isRegularFile).forEach(files::add);

        Map<String, String> properties = new HashMap<>(gradleProperties(projectDir.resolve(GRADLE_PROPERTIES)));
        Map<Path, List<String>> contents = new HashMap<>();
        for (Path file : files) {
            try {
                List<String> lines = Files.readAllLines(file);
                contents.put(file, lines);
                lines.forEach(line -> definition(stripComment(line)).ifPresent(d -> properties.putIfAbsent(d[0], d[1])));
            } catch (IOException e) {
                logger.warnf("Cannot read the build file %s: %s", file, e.getMessage());
            }
        }
        for (Path file : files) {
            List<String> lines = contents.getOrDefault(file, List.of());
            for (int i = 0; i < lines.size(); i++) {
                detector.parse(stripComment(lines.get(i)), properties,
                        projectDir.relativize(file) + ":" + (i + 1));
            }
        }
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

    private void parse(String line, Map<String, String> properties, String location) {
        String resolved = resolve(line, properties);

        Matcher plugin = PLUGIN_ID.matcher(resolved);
        if (plugin.find()) {
            plugins.add(new Declaration("plugin", plugin.group(1), resolvedOrNull(plugin.group(2)), location));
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
     * Resolves the properties referenced in the line: an unknown property is kept as is.
     */
    static String resolve(String line, Map<String, String> properties) {
        String resolved = line;
        // The value of a property may reference another property: a few passes are enough
        for (int pass = 0; pass < 5 && resolved.contains("$"); pass++) {
            Matcher matcher = PROPERTY_REFERENCE.matcher(resolved);
            StringBuilder sb = new StringBuilder();
            while (matcher.find()) {
                String name = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
                String value = properties.get(name);
                matcher.appendReplacement(sb, Matcher.quoteReplacement(value != null ? value : matcher.group()));
            }
            matcher.appendTail(sb);
            if (sb.toString().equals(resolved)) {
                break;
            }
            resolved = sb.toString();
        }
        return resolved;
    }

    /**
     * A version which is set and has no unresolved property.
     */
    private static String resolvedOrNull(String version) {
        return version == null || version.isBlank() || version.contains("$") ? null : version.trim();
    }

    private static Optional<String[]> definition(String line) {
        Matcher m = PROPERTY_DEFINITION.matcher(line);
        if (m.find()) {
            return Optional.of(new String[] { m.group(1), m.group(2) });
        }
        m = PROPERTY_SET.matcher(line);
        return m.find() ? Optional.of(new String[] { m.group(1), m.group(2) }) : Optional.empty();
    }

    private static String stripComment(String line) {
        String trimmed = line.trim();
        if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
            return "";
        }
        // A comment at the end of a line, but not the // of a URL in a string (e.g. "https://...")
        int comment = line.indexOf(" //");
        return comment < 0 ? line : line.substring(0, comment);
    }

    private static Map<String, String> gradleProperties(Path file) {
        Map<String, String> properties = new HashMap<>();
        if (!Files.isRegularFile(file)) {
            return properties;
        }
        Properties p = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            p.load(reader);
        } catch (IOException | IllegalArgumentException e) {
            logger.warnf("Cannot read %s: %s", file, e.getMessage());
            return properties;
        }
        p.stringPropertyNames().forEach(name -> properties.put(name, p.getProperty(name).trim()));
        return properties;
    }
}
