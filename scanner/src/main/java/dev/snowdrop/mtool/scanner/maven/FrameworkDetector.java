package dev.snowdrop.mtool.scanner.maven;

import java.util.function.Function;
import dev.snowdrop.mtool.model.analyze.match.FrameworkMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.analyze.match.Match;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.apache.maven.model.Dependency;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.Model;
import org.apache.maven.model.Parent;
import org.apache.maven.model.Plugin;

/**
 * Detects the frameworks (spring-boot, spring, quarkus) used by a Maven project and their version.
 * <p>
 * A framework is detected from what the project <b>declares</b> in its pom.xml (raw model): the parent, the BOMs imported
 * in the dependencyManagement, the direct dependencies and the plugins. A BOM manages many artifacts which are not used
 * by the project, so the managed artifacts are not used for the detection.
 * <p>
 * The version is read from the <b>effective</b> model, where the parent, the imported BOMs and the properties are
 * resolved: the version of a marker artifact of the framework (e.g. org.springframework.boot:spring-boot). When the
 * effective model is not available (e.g. offline and the parent is not in the local repository), the version is read
 * from the raw model: the version of the parent, BOM, plugin or dependency which declares the framework.
 */
public class FrameworkDetector {

    public static final String SPRING_BOOT = "spring-boot";
    public static final String SPRING = "spring";
    public static final String QUARKUS = "quarkus";
    public static final List<String> FRAMEWORKS = List.of(SPRING_BOOT, SPRING, QUARKUS);

    /**
     * An element of the raw model which declares a framework.
     */
    private record Declaration(String kind, String groupId, String artifactId, String version, InputLocation location) {

        String describe() {
            return kind + " " + groupId + ":" + artifactId + (version == null || version.isBlank() ? "" : ":" + version);
        }
    }

    private final Model rawModel;
    private final Model effectiveModel;
    private final Function<InputLocation, Location> locator;

    /**
     * @param rawModel the model of the pom.xml as written, read with the locations
     * @param effectiveModel the effective model, null when it cannot be built
     * @param locator converts a location of the model, e.g. to pom.xml:4:11
     */
    public FrameworkDetector(Model rawModel, Model effectiveModel, Function<InputLocation, Location> locator) {
        this.rawModel = Objects.requireNonNull(rawModel);
        this.effectiveModel = effectiveModel;
        this.locator = Objects.requireNonNull(locator);
    }

    /**
     * The match for a query: without version for {@code framework}, with the version ({@link Match#UNKNOWN} when it cannot be
     * found) for {@code framework.version}.
     *
     * @param framework a detected framework, its version null when it cannot be found
     */
    public static FrameworkMatch forQuery(FrameworkMatch framework, boolean withVersion) {
        String version = withVersion ? Objects.requireNonNullElse(framework.version(), Match.UNKNOWN) : null;
        return new FrameworkMatch(framework.name(), version, framework.location(), framework.description());
    }

    /**
     * The frameworks detected in the project, in the order of {@link #FRAMEWORKS}.
     */
    public List<FrameworkMatch> detect() {
        List<FrameworkMatch> frameworks = new ArrayList<>();
        for (String name : FRAMEWORKS) {
            detect(name).ifPresent(frameworks::add);
        }
        return frameworks;
    }

    /**
     * The framework {@code name} if it is detected in the project.
     */
    public Optional<FrameworkMatch> detect(String name) {
        return switch (name) {
            case SPRING_BOOT -> springBoot();
            case SPRING -> spring();
            case QUARKUS -> quarkus();
            default -> Optional.empty();
        };
    }

    private Optional<FrameworkMatch> springBoot() {
        Optional<Declaration> declaration = first(
                // Any Spring Boot parent: spring-boot-starter-parent, or spring-boot-dependencies used as the parent
                parent(p -> "org.springframework.boot".equals(p.getGroupId())),
                bomImport(d -> is(d.getGroupId(), d.getArtifactId(), "org.springframework.boot", "spring-boot-dependencies")),
                dependency(d -> "org.springframework.boot".equals(d.getGroupId())),
                plugin(p -> is(p.getGroupId(), p.getArtifactId(), "org.springframework.boot", "spring-boot-maven-plugin")));
        return declaration.map(d -> framework(SPRING_BOOT, d, "org.springframework.boot", "spring-boot"));
    }

    private Optional<FrameworkMatch> spring() {
        // A Spring Boot application uses the Spring Framework, whose version is managed by Spring Boot
        Optional<Declaration> declaration = first(
                dependency(d -> "org.springframework".equals(d.getGroupId())),
                bomImport(d -> is(d.getGroupId(), d.getArtifactId(), "org.springframework", "spring-framework-bom")));
        if (declaration.isEmpty()) {
            return springBoot().map(sb -> new FrameworkMatch(SPRING,
                    managedVersion("org.springframework", "spring-core").orElse(null),
                    sb.location(), "via " + SPRING_BOOT + " (" + sb.description() + ")"));
        }
        return declaration.map(d -> framework(SPRING, d, "org.springframework", "spring-core"));
    }

    private Optional<FrameworkMatch> quarkus() {
        Optional<Declaration> declaration = first(
                bomImport(d -> "quarkus-bom".equals(d.getArtifactId())
                        && ("io.quarkus.platform".equals(d.getGroupId()) || "io.quarkus".equals(d.getGroupId()))),
                parent(p -> "io.quarkus".equals(p.getGroupId())),
                dependency(d -> "io.quarkus".equals(d.getGroupId())),
                plugin(p -> "quarkus-maven-plugin".equals(p.getArtifactId())
                        && ("io.quarkus.platform".equals(p.getGroupId()) || "io.quarkus".equals(p.getGroupId()))));
        return declaration.map(d -> framework(QUARKUS, d, "io.quarkus", "quarkus-core"));
    }

    /**
     * The framework: its version is the version of the marker artifact in the effective model, otherwise the version
     * of its declaration in the raw model. The version is null (unknown) when it still contains a property which cannot
     * be resolved from the pom.xml (e.g. defined by a parent which is not available, or ${revision}): the declaration
     * keeps the unresolved value to show why.
     */
    private FrameworkMatch framework(String name, Declaration declaration, String markerGroupId, String markerArtifactId) {
        String version = managedVersion(markerGroupId, markerArtifactId)
                .orElseGet(() -> isResolved(declaration.version()) ? declaration.version() : null);
        return new FrameworkMatch(name, version, locator.apply(declaration.location()), declaration.describe());
    }

    /**
     * The version of the artifact in the effective model: a direct dependency or a managed dependency (parent, BOM).
     */
    private Optional<String> managedVersion(String groupId, String artifactId) {
        if (effectiveModel == null) {
            return Optional.empty();
        }
        Stream<Dependency> dependencies = effectiveModel.getDependencies().stream();
        if (effectiveModel.getDependencyManagement() != null) {
            dependencies = Stream.concat(dependencies, effectiveModel.getDependencyManagement().getDependencies().stream());
        }
        return dependencies
                .filter(d -> is(d.getGroupId(), d.getArtifactId(), groupId, artifactId))
                .map(Dependency::getVersion)
                .filter(FrameworkDetector::isResolved)
                .findFirst();
    }

    @SafeVarargs
    private static Optional<Declaration> first(Optional<Declaration>... declarations) {
        return Stream.of(declarations).flatMap(Optional::stream).findFirst();
    }

    private Optional<Declaration> parent(Predicate<Parent> filter) {
        Parent p = rawModel.getParent();
        if (p == null || !filter.test(p)) {
            return Optional.empty();
        }
        return Optional.of(new Declaration("parent", p.getGroupId(), p.getArtifactId(), resolve(p.getVersion()),
                p.getLocation("")));
    }

    private Optional<Declaration> bomImport(Predicate<Dependency> filter) {
        if (rawModel.getDependencyManagement() == null) {
            return Optional.empty();
        }
        return rawModel.getDependencyManagement().getDependencies().stream()
                .filter(d -> "import".equals(d.getScope()) && "pom".equals(d.getType()))
                .map(this::resolved)
                .filter(filter)
                .findFirst()
                .map(d -> new Declaration("BOM", d.getGroupId(), d.getArtifactId(), d.getVersion(), d.getLocation("")));
    }

    private Optional<Declaration> dependency(Predicate<Dependency> filter) {
        return rawModel.getDependencies().stream()
                .map(this::resolved)
                .filter(filter)
                .findFirst()
                .map(d -> new Declaration("dependency", d.getGroupId(), d.getArtifactId(), d.getVersion(),
                        d.getLocation("")));
    }

    private Optional<Declaration> plugin(Predicate<Plugin> filter) {
        if (rawModel.getBuild() == null) {
            return Optional.empty();
        }
        Stream<Plugin> plugins = rawModel.getBuild().getPlugins().stream();
        if (rawModel.getBuild().getPluginManagement() != null) {
            plugins = Stream.concat(plugins, rawModel.getBuild().getPluginManagement().getPlugins().stream());
        }
        return plugins
                .filter(p -> filter.test(p))
                .findFirst()
                .map(p -> new Declaration("plugin", resolve(p.getGroupId()), resolve(p.getArtifactId()),
                        resolve(p.getVersion()), p.getLocation("")));
    }

    /**
     * A copy of the dependency of the raw model where the properties of its groupId, artifactId and version are
     * resolved (e.g. ${quarkus.platform.version}). The locations of the dependency are kept.
     */
    private Dependency resolved(Dependency dependency) {
        Dependency d = dependency.clone();
        d.setGroupId(resolve(dependency.getGroupId()));
        d.setArtifactId(resolve(dependency.getArtifactId()));
        d.setVersion(resolve(dependency.getVersion()));
        return d;
    }

    /**
     * Resolves the ${...} properties of the raw model (and ${project.version}) in the value. A property which cannot be
     * resolved is kept as is.
     */
    String resolve(String value) {
        if (value == null || !value.contains("${")) {
            return value;
        }
        String resolved = value;
        Properties properties = rawModel.getProperties();
        // Resolve the properties defined with other properties, e.g. <a>${b}</a>: a few passes are enough
        for (int pass = 0; pass < 5 && resolved.contains("${"); pass++) {
            for (Map.Entry<Object, Object> property : properties.entrySet()) {
                resolved = resolved.replace("${" + property.getKey() + "}", String.valueOf(property.getValue()));
            }
            if (rawModel.getVersion() != null) {
                resolved = resolved.replace("${project.version}", rawModel.getVersion());
            }
        }
        return resolved;
    }

    /**
     * A version which is set and has no unresolved ${...} property.
     */
    private static boolean isResolved(String version) {
        return version != null && !version.isBlank() && !version.contains("${");
    }

    private static boolean is(String groupId, String artifactId, String expectedGroupId, String expectedArtifactId) {
        return expectedGroupId.equals(groupId) && expectedArtifactId.equals(artifactId);
    }
}
