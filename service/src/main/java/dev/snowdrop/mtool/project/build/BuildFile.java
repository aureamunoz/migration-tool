package dev.snowdrop.mtool.project.build;

import dev.snowdrop.mtool.model.analyze.match.BuildToolMatch;
import dev.snowdrop.mtool.project.JavaSources;
import dev.snowdrop.mtool.project.TextFiles;
import dev.snowdrop.mtool.scanner.application.BuildToolDetector;
import org.jboss.logging.Logger;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Declared dependencies of a Maven or Gradle project.
 *
 * For Maven, only the {@code <dependency>} elements of {@code project/dependencies} and
 * {@code project/profiles/profile/dependencies} are considered: entries of {@code dependencyManagement},
 * plugin dependencies, exclusions and XML comments are ignored. The poms of the sub-modules found under
 * the project directory are included.
 *
 * For Gradle, the root and sub-project build files ({@code build.gradle(.kts)}) are searched without their comments.
 *
 * The build tool is detected by {@link BuildToolDetector}: Maven wins when the project has the build files of both.
 *
 * Not supported: the version catalogs ({@code gradle/libs.versions.toml})
 */
public final class BuildFile {

    private static final Logger logger = Logger.getLogger(BuildFile.class);

    private static final List<String> GRADLE_FILES = List.of("build.gradle", "build.gradle.kts");

    private final BuildToolMatch.Type buildTool;
    private final Set<String> mavenCoordinates;
    private final String gradleContent;

    private BuildFile(BuildToolMatch.Type buildTool, Set<String> mavenCoordinates, String gradleContent) {
        this.buildTool = buildTool;
        this.mavenCoordinates = mavenCoordinates;
        this.gradleContent = gradleContent;
    }

    /**
     * @param projectDir project root
     * @param moduleBuildFiles build files of the sub-modules (pom.xml or build.gradle[.kts]), may be empty
     */
    /**
     * The build tool of the project, empty when it has no build file. Maven wins when the project has the build
     * files of both build tools, e.g. during a migration.
     */
    public static Optional<BuildToolMatch.Type> detect(Path projectDir) {
        return BuildToolDetector.detect(projectDir).stream().findFirst().map(BuildToolMatch::name);
    }

    public static BuildFile load(Path projectDir, List<Path> moduleBuildFiles) {
        BuildToolMatch.Type buildTool = detect(projectDir).orElse(null);
        if (buildTool == BuildToolMatch.Type.Maven) {
            Set<String> coordinates = new HashSet<>();
            Stream.concat(Stream.of(projectDir.resolve("pom.xml")), moduleBuildFiles.stream())
                    .filter(p -> p.getFileName().toString().equals("pom.xml"))
                    .distinct()
                    .forEach(pom -> coordinates.addAll(mavenDependencies(pom)));
            return new BuildFile(BuildToolMatch.Type.Maven, coordinates, "");
        }
        if (buildTool == BuildToolMatch.Type.Gradle) {
            StringBuilder content = new StringBuilder();
            Stream.concat(GRADLE_FILES.stream().map(projectDir::resolve), moduleBuildFiles.stream())
                    .filter(p -> GRADLE_FILES.contains(p.getFileName().toString()))
                    .filter(Files::exists)
                    .distinct()
                    .forEach(f -> content.append(JavaSources.stripComments(TextFiles.read(f))).append('\n'));
            return new BuildFile(BuildToolMatch.Type.Gradle, Set.of(), content.toString());
        }
        return new BuildFile(null, Set.of(), "");
    }

    public boolean exists() {
        return buildTool != null;
    }

    /** The build tool of the project, null when it has no build file. */
    public BuildToolMatch.Type buildTool() {
        return buildTool;
    }

    public boolean hasDependency(Dependency dependency) {
        String groupId = dependency.groupId();
        if (buildTool == BuildToolMatch.Type.Maven) {
            return dependency.anyArtifact()
                    ? mavenCoordinates.stream().anyMatch(c -> c.startsWith(groupId + ":"))
                    : mavenCoordinates.contains(groupId + ":" + dependency.artifactId());
        }
        if (buildTool == BuildToolMatch.Type.Gradle) {
            // "group:artifact" followed by a version separator or a closing quote, so that
            // io.quarkus:quarkus-qute does not match io.quarkus:quarkus-qute-web
            String artifact = dependency.anyArtifact() ? "[\\w.-]+" : Pattern.quote(dependency.artifactId());
            return Pattern.compile("[\"']" + Pattern.quote(groupId) + ":" + artifact + "(?=[:\"'@])")
                    .matcher(gradleContent).find();
        }
        return false;
    }

    public boolean hasAnyDependency(List<Dependency> dependencies) {
        return dependencies.stream().anyMatch(this::hasDependency);
    }

    private static Set<String> mavenDependencies(Path pom) {
        Set<String> coordinates = new HashSet<>();
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document doc = factory.newDocumentBuilder().parse(pom.toFile());
            NodeList dependencies = doc.getElementsByTagName("dependency");
            for (int i = 0; i < dependencies.getLength(); i++) {
                Element dependency = (Element) dependencies.item(i);
                if (isDeclaredDependency(dependency)) {
                    String groupId = childText(dependency, "groupId");
                    String artifactId = childText(dependency, "artifactId");
                    if (groupId != null && artifactId != null) {
                        coordinates.add(groupId + ":" + artifactId);
                    }
                }
            }
        } catch (Exception e) {
            logger.warnf("Could not parse %s: %s", pom, e.getMessage());
        }
        return coordinates;
    }

    /** True for project/dependencies/dependency and project/profiles/profile/dependencies/dependency. */
    private static boolean isDeclaredDependency(Element dependency) {
        Node dependencies = dependency.getParentNode();
        if (dependencies == null || !"dependencies".equals(dependencies.getNodeName())) {
            return false;
        }
        Node owner = dependencies.getParentNode();
        return owner != null && ("project".equals(owner.getNodeName()) || "profile".equals(owner.getNodeName()));
    }

    private static String childText(Element parent, String tagName) {
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element && tagName.equals(element.getTagName())) {
                return element.getTextContent().trim();
            }
        }
        return null;
    }
}
