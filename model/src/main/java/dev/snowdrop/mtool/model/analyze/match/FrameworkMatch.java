package dev.snowdrop.mtool.model.analyze.match;

import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Match of the queries {@code find application.framework} / {@code find pom.framework} (the version is not set) and
 * {@code find application.framework.version} / {@code find pom.framework.version} (the version is set,
 * {@link Match#UNKNOWN} when it cannot be found).
 *
 * @param name the framework: spring-boot, spring or quarkus
 * @param version the version of the framework: null (left out of the JSON) for the queries without version,
 *        {@link Match#UNKNOWN} when it cannot be found
 * @param location where the framework is declared, e.g. pom.xml:4:11 or build.gradle:3
 * @param description how the framework is declared, e.g. "parent org.springframework.boot:spring-boot-starter-parent:3.5.3"
 *        or "via spring-boot (plugin org.springframework.boot:3.5.9)"
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FrameworkMatch(String name, String version, Location location, String description) implements Match {

    public FrameworkMatch {
        Objects.requireNonNull(name, "name");
    }

    /**
     * @return e.g. {@code spring-boot | pom.xml:4:11 | parent ...}, or with the version
     *         {@code spring-boot:3.5.3 | pom.xml:4:11 | parent ...}
     */
    @Override
    public String toString() {
        return String.format("%s | %s | %s", version == null ? name : name + ":" + version, location, description);
    }
}
