package dev.snowdrop.mtool.scanner.maven;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import dev.snowdrop.mtool.model.analyze.match.JavaVersionMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.codehaus.plexus.util.xml.Xpp3Dom;

/**
 * Detects the Java level a Maven project compiles for, see
 * <a href="https://maven.apache.org/plugins/maven-compiler-plugin/">maven-compiler-plugin</a>. The first value found
 * wins:
 * <ol>
 * <li>the {@code <release>} of the {@code <configuration>} of the maven-compiler-plugin (in {@code <plugins>}, then
 * {@code <pluginManagement>}): a parameter set in the configuration overrides its property</li>
 * <li>the property {@code maven.compiler.release}: the release takes precedence over source/target</li>
 * <li>the {@code <source>}, then {@code <target>} of the configuration of the maven-compiler-plugin</li>
 * <li>the properties {@code maven.compiler.source}, then {@code maven.compiler.target}</li>
 * <li>otherwise: not set, the default of the maven-compiler-plugin</li>
 * </ol>
 * The value is read from the <b>effective</b> model (parents, BOMs and properties resolved). The declaration is read
 * from the raw models of the project and of its parents (lineage), to show where the value comes from: e.g. the
 * {@code spring-boot-starter-parent} defines {@code maven.compiler.release=${java.version}} and the project
 * {@code java.version=21}: the location is the one of {@code java.version} in the pom.xml of the project. When the
 * effective model cannot be built (e.g. offline and the parent is not in the local repository), the values are read
 * from the raw models only.
 */
public class JavaVersionDetector {

    static final String RELEASE = "maven.compiler.release";
    static final String SOURCE = "maven.compiler.source";
    static final String TARGET = "maven.compiler.target";
    static final String COMPILER_PLUGIN = "maven-compiler-plugin";

    private static final Pattern REFERENCE = Pattern.compile("\\$\\{([^}]+)}");

    /**
     * A property defined by a model of the lineage.
     */
    private record Definition(String key, String value, InputLocation location) {
    }

    private final List<Model> lineage;
    private final Model effectiveModel;
    private final Function<InputLocation, Location> locator;
    private final String pomFile;

    /**
     * @param lineage the raw models (with their locations): the project first, then its parents
     * @param effectiveModel the effective model, null when it cannot be built
     * @param locator converts a location of a model, e.g. to pom.xml:20
     * @param pomFile the pom.xml of the project, relative to the project, used when there is no location
     */
    public JavaVersionDetector(List<Model> lineage, Model effectiveModel, Function<InputLocation, Location> locator,
            String pomFile) {
        this.lineage = List.copyOf(lineage);
        this.effectiveModel = effectiveModel;
        this.locator = Objects.requireNonNull(locator);
        this.pomFile = pomFile;
    }

    /**
     * The Java level of the project: its version is null when the project does not declare it.
     */
    public JavaVersionMatch detect() {
        return compilerPlugin("release")
                .or(() -> property(RELEASE))
                .or(() -> compilerPlugin("source"))
                .or(() -> compilerPlugin("target"))
                .or(() -> property(SOURCE))
                .or(() -> property(TARGET))
                .orElseGet(() -> new JavaVersionMatch(null, Location.of(pomFile), "not set (Maven default)"));
    }

    private Optional<JavaVersionMatch> property(String key) {
        String effectiveValue = effectiveModel == null ? null : effectiveModel.getProperties().getProperty(key);
        Optional<Definition> definition = definition(key);
        if (definition.isEmpty()) {
            // e.g. defined by a profile or a system property: no declaration in the poms
            return isResolved(effectiveValue)
                    ? Optional.of(new JavaVersionMatch(JavaVersionMatch.normalize(effectiveValue), Location.of(pomFile),
                            "property " + key))
                    : Optional.empty();
        }
        // Follow the references to other properties: maven.compiler.release=${java.version} → java.version=21
        List<String> chain = new ArrayList<>();
        Definition last = definition.get();
        chain.add(last.key() + "=" + last.value());
        for (int i = 0; i < 5; i++) {
            Matcher reference = REFERENCE.matcher(last.value());
            if (!reference.find()) {
                break;
            }
            Optional<Definition> next = definition(reference.group(1));
            if (next.isEmpty()) {
                break;
            }
            last = next.get();
            chain.add(last.key() + "=" + last.value());
        }
        String value = isResolved(effectiveValue) ? effectiveValue : last.value();
        if (!isResolved(value)) {
            return Optional.empty();
        }
        return Optional.of(new JavaVersionMatch(JavaVersionMatch.normalize(value), locate(last.location()),
                "property " + String.join(" → ", chain)));
    }

    /**
     * The first model of the lineage which defines the property: the project overrides its parents.
     */
    private Optional<Definition> definition(String key) {
        for (Model model : lineage) {
            String value = model.getProperties().getProperty(key);
            if (value != null) {
                InputLocation properties = model.getLocation("properties");
                return Optional.of(new Definition(key, value.trim(),
                        properties == null ? null : properties.getLocation(key)));
            }
        }
        return Optional.empty();
    }

    private Optional<JavaVersionMatch> compilerPlugin(String parameter) {
        Stream<Plugin> plugins = Stream.empty();
        for (Model model : effectiveModel != null ? List.of(effectiveModel) : lineage) {
            if (model.getBuild() == null) {
                continue;
            }
            plugins = Stream.concat(plugins, model.getBuild().getPlugins().stream());
            if (model.getBuild().getPluginManagement() != null) {
                plugins = Stream.concat(plugins, model.getBuild().getPluginManagement().getPlugins().stream());
            }
        }
        return plugins
                .filter(p -> COMPILER_PLUGIN.equals(p.getArtifactId()))
                .map(p -> p.getConfiguration() instanceof Xpp3Dom configuration ? configuration.getChild(parameter) : null)
                .filter(Objects::nonNull)
                .filter(child -> isResolved(child.getValue()))
                .findFirst()
                .map(child -> new JavaVersionMatch(JavaVersionMatch.normalize(child.getValue()),
                        locate(child.getInputLocation() instanceof InputLocation l ? l : null),
                        COMPILER_PLUGIN + " <" + parameter + ">" + child.getValue().trim() + "</" + parameter + ">"));
    }

    private Location locate(InputLocation location) {
        return location == null ? Location.of(pomFile) : locator.apply(location);
    }

    private static boolean isResolved(String value) {
        return value != null && !value.isBlank() && !value.contains("${");
    }
}
