package dev.snowdrop.mtool.model.application;

/**
 * Build tool of a project.
 * <p>
 * As Quarkit MCP runs outside the build of the project: the build tool is then detected from the build files of the project
 * and its version from the wrapper (if available).
 *
 * @param type the build tool
 * @param version the version of the build tool, from the wrapper of the project. Null when the project has no wrapper
 */
public record BuildTool(Type type, String version) {

    public enum Type {
        Maven,
        Gradle
    }
}
