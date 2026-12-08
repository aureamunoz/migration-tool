package dev.snowdrop.mtool.model.application;

/**
 * The Java level an application compiles for, as declared by its build file.
 *
 * @param version the Java level, e.g. "21" ("1.8" is reported as "8"), null when the build file does not declare it
 * @param location where it is declared: the file, relative to the application (or the file name of a parent pom), and
 *        the line, e.g. "pom.xml:20"
 * @param declaration how it is declared, e.g. "property maven.compiler.release=${java.version} → java.version=21"
 */
public record JavaVersion(String version, String location, String declaration) {

    /**
     * The Java level without the "1." prefix of the old versions: "1.8" → "8", "1_8" → "8", "17" → "17".
     */
    public static String normalize(String version) {
        if (version == null) {
            return null;
        }
        String v = version.trim().replace('_', '.');
        return v.startsWith("1.") ? v.substring(2) : v;
    }
}
