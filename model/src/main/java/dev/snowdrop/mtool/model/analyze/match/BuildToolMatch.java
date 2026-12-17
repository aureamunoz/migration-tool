package dev.snowdrop.mtool.model.analyze.match;

import java.util.Objects;

/**
 * Match of the query {@code find application.buildtool}: a build tool of the project.
 * <p>
 * As Quarkit is not started by a Maven or Gradle plugin, then the build tool
 * is detected from the build file(s) of the project and its version from the wrapper (if available).
 *
 * @param name the build tool
 * @param version the version of the build tool, from the wrapper of the project. {@link Match#UNKNOWN} when the
 *        project has no wrapper or the wrapper does not declare it (null is replaced by {@link Match#UNKNOWN})
 */
public record BuildToolMatch(Type name, String version) implements Match {

    public enum Type {
        Maven,
        Gradle
    }

    public BuildToolMatch {
        Objects.requireNonNull(name, "name");
        version = Objects.requireNonNullElse(version, UNKNOWN);
    }

    @Override
    public String toString() {
        return name + ":" + version;
    }
}
