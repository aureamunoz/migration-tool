package dev.snowdrop.mtool.scanner.application;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jboss.logging.Logger;

/**
 * The lines of the build files at the root of a Gradle project: {@code build.gradle(.kts)}, then
 * {@code settings.gradle(.kts)} (Groovy or Kotlin DSL).
 * <p>
 * The build files are code which cannot be evaluated without Gradle: the readers (frameworks, Java version) search the
 * lines, as text, for what the project <b>declares</b>. The comments are removed and the properties {@code ${name}} /
 * {@code $name} are resolved from {@code gradle.properties} and from the simple definitions of the build files
 * ({@code ext.name = '1.0'}, {@code extra["name"] = "1.0"}, {@code def name = '1.0'}, {@code val name = "1.0"},
 * {@code set("name", "1.0")}).
 * <p>
 * Not supported: the version catalogs ({@code gradle/libs.versions.toml}) and the build files of the sub-projects.
 */
final class GradleBuildFiles {

    private static final Logger logger = Logger.getLogger(GradleBuildFiles.class);

    static final List<String> BUILD_FILES = List.of("build.gradle", "build.gradle.kts");
    static final List<String> SETTINGS_FILES = List.of("settings.gradle", "settings.gradle.kts");
    static final String GRADLE_PROPERTIES = "gradle.properties";

    /**
     * A line of a build file.
     *
     * @param text the line without comment, its properties resolved (an unknown property is kept as is)
     * @param file the build file, relative to the project, e.g. "build.gradle"
     * @param location the file and the line, e.g. "build.gradle:4"
     */
    record Line(String text, String file, String location) {
    }

    // ext.name = 'v' | ext['name'] = 'v' | extra["name"] = "v" | def name = 'v' | val name = "v"
    private static final Pattern PROPERTY_DEFINITION = Pattern.compile(
            "^\\s*(?:ext\\.|ext\\[\\s*['\"]|extra\\[\\s*['\"]|project\\.ext\\.|def\\s+|val\\s+|var\\s+)([\\w.]+)['\"]?\\]?\\s*(?::\\s*String\\s*)?=\\s*['\"]([^'\"$]+)['\"]");
    // set("name", "v")
    private static final Pattern PROPERTY_SET = Pattern
            .compile("\\bset\\s*\\(\\s*['\"]([\\w.]+)['\"]\\s*,\\s*['\"]([^'\"$]+)['\"]");
    // ${name}, ${project.name}, $name
    private static final Pattern PROPERTY_REFERENCE = Pattern.compile("\\$\\{(?:project\\.)?([\\w.]+)}|\\$([A-Za-z_]\\w*)");

    private GradleBuildFiles() {
    }

    /**
     * The build files of the project which exist, build files first.
     */
    static List<Path> files(Path projectDir) {
        List<Path> files = new ArrayList<>();
        BUILD_FILES.stream().map(projectDir::resolve).filter(Files::isRegularFile).forEach(files::add);
        SETTINGS_FILES.stream().map(projectDir::resolve).filter(Files::isRegularFile).forEach(files::add);
        return files;
    }

    /**
     * The lines of the build files of the project: empty when the project has no Gradle build file.
     */
    static List<Line> read(Path projectDir) {
        List<Path> files = files(projectDir);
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
        List<Line> result = new ArrayList<>();
        for (Path file : files) {
            String name = projectDir.relativize(file).toString();
            List<String> lines = contents.getOrDefault(file, List.of());
            for (int i = 0; i < lines.size(); i++) {
                result.add(new Line(resolve(stripComment(lines.get(i)), properties), name, name + ":" + (i + 1)));
            }
        }
        return result;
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
