package dev.snowdrop.mtool.model.analyze.match;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Match of the query {@code find pom.dependency is (gavs='org.springframework.boot:spring-boot-starter-web')} (or
 * {@code find all pom.dependency}): a dependency, or the parent, declared in a pom.xml.
 *
 * @param groupId the groupId
 * @param artifactId the artifactId
 * @param version the version, resolved from the effective model by the maven scanner ({@link Match#UNKNOWN} when it
 *        cannot be resolved); null (left out of the JSON) for the treesitter scanner, which does not read it
 * @param location the pom.xml, relative to the application (or the file name of a parent pom of the local
 *        repository), and the position of the {@code <dependency>} (or {@code <parent>}) element
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DependencyMatch(String groupId, String artifactId, String version, Location location) implements Match {

    /**
     * @return e.g. {@code pom.xml:12:5 | org.springframework.boot:spring-boot-starter-web:3.5.3}, without the version
     *         when it is not read
     */
    @Override
    public String toString() {
        return location + " | " + groupId + ":" + artifactId + (version == null ? "" : ":" + version);
    }
}
