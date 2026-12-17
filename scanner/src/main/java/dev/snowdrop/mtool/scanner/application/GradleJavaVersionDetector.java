package dev.snowdrop.mtool.scanner.application;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.snowdrop.mtool.model.analyze.match.JavaVersionMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;

/**
 * Detects the Java level a Gradle project compiles for, from the lines of its build files ({@link GradleBuildFiles}).
 * The first value found wins:
 * <ol>
 * <li>the release of the compile task: {@code options.release = 21}, {@code options.release.set(21)}: it takes
 * precedence over the toolchain and source/target</li>
 * <li>the toolchain: {@code java { toolchain { languageVersion = JavaLanguageVersion.of(21) } }},
 * {@code languageVersion.set(JavaLanguageVersion.of(21))}, Kotlin {@code jvmToolchain(21)}</li>
 * <li>{@code sourceCompatibility}, then {@code targetCompatibility}: {@code '17'}, {@code 1.8},
 * {@code JavaVersion.VERSION_17}, {@code JavaVersion.toVersion('17')}</li>
 * <li>otherwise: not set, Gradle compiles for the JDK which runs it</li>
 * </ol>
 */
final class GradleJavaVersionDetector {

    private static final String VERSION = "['\"]?(\\d+(?:[._]\\d+)?)['\"]?";
    private static final Pattern RELEASE = Pattern.compile("\\boptions\\.release(?:\\.set\\s*\\(|\\s*=)\\s*" + VERSION);
    private static final Pattern TOOLCHAIN = Pattern
            .compile("(?:\\bJavaLanguageVersion\\.of|\\bjvmToolchain)\\s*\\(\\s*" + VERSION + "\\s*\\)");
    private static final String COMPATIBILITY = "\\s*(?:=|\\.set\\s*\\()\\s*(?:JavaVersion\\.VERSION_(\\d+(?:_\\d+)?)|JavaVersion\\.toVersion\\s*\\(\\s*"
            + VERSION + "\\s*\\)|" + VERSION + ")";
    private static final Pattern SOURCE = Pattern.compile("\\bsourceCompatibility" + COMPATIBILITY);
    private static final Pattern TARGET = Pattern.compile("\\btargetCompatibility" + COMPATIBILITY);

    private GradleJavaVersionDetector() {
    }

    /**
     * The Java level of the project: its version is null when the build files do not declare it.
     */
    static JavaVersionMatch detect(Path projectDir) {
        List<GradleBuildFiles.Line> lines = GradleBuildFiles.read(projectDir);
        return find(lines, RELEASE)
                .or(() -> find(lines, TOOLCHAIN))
                .or(() -> find(lines, SOURCE))
                .or(() -> find(lines, TARGET))
                .orElseGet(() -> new JavaVersionMatch(null,
                        Location.of(lines.isEmpty() ? GradleBuildFiles.BUILD_FILES.get(0) : lines.get(0).file()),
                        "not set (Gradle default: the JDK running Gradle)"));
    }

    private static Optional<JavaVersionMatch> find(List<GradleBuildFiles.Line> lines, Pattern pattern) {
        for (GradleBuildFiles.Line line : lines) {
            Matcher matcher = pattern.matcher(line.text());
            if (matcher.find()) {
                String version = null;
                for (int group = 1; group <= matcher.groupCount() && version == null; group++) {
                    version = matcher.group(group);
                }
                return Optional
                        .of(new JavaVersionMatch(JavaVersionMatch.normalize(version), Location.of(line.file(), line.number()),
                                matcher.group().trim()));
            }
        }
        return Optional.empty();
    }
}
