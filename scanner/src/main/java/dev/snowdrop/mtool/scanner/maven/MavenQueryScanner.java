package dev.snowdrop.mtool.scanner.maven;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.MavenGav;
import dev.snowdrop.mtool.model.application.JavaVersion;
import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.scanner.QueryScanner;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.InputSource;
import org.apache.maven.model.Model;
import org.apache.maven.model.Parent;
import org.apache.maven.model.building.DefaultModelBuilderFactory;
import org.apache.maven.model.building.DefaultModelBuildingRequest;
import org.apache.maven.model.building.ModelBuilder;
import org.apache.maven.model.building.ModelBuildingRequest;
import org.apache.maven.model.building.ModelBuildingResult;
import org.apache.maven.model.io.xpp3.MavenXpp3ReaderEx;
import org.jboss.logging.Logger;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

/**
 * Scanner implementation for Maven POM queries. Handles queries like pom.dependency, pom.framework,
 * pom.framework.version and pom.java.version.
 */
public class MavenQueryScanner implements QueryScanner {
    private static final Logger logger = Logger.getLogger(MavenQueryScanner.class);

    static final String FRAMEWORK = "framework";
    static final String FRAMEWORK_VERSION = "framework.version";
    static final String JAVA_VERSION = "java.version";
    static final String UNKNOWN_VERSION = "unknown";

    private ModelBuilder modelBuilder = null;
    private final Path localRepository;
    private final boolean offline;

    public MavenQueryScanner() {
        this(RepositoryModelResolver.defaultLocalRepository(), false);
    }

    /**
     * @param localRepository the local Maven repository used to resolve the parents and BOMs
     * @param offline true to only use the local repository (e.g. for the tests)
     */
    public MavenQueryScanner(Path localRepository, boolean offline) {
        this.localRepository = localRepository;
        this.offline = offline;
    }

    @Deprecated
    @Override
    public List<Result> executeQueries(Config config, Set<Query> queries) {
        logger.infof("Maven scanner executing %d queries", queries.size());

        List<Result> allResults = new ArrayList<>();

        for (Query q : queries) {
            List<Result> partial = scansCodeFor(config, q);

            if (partial != null && !partial.isEmpty()) {
                allResults.addAll(partial);
            }
        }

        logger.infof("Maven scanner completed. Total matches found: %d", allResults.size());
        return allResults;
    }

    @Override
    public List<Result> scansCodeFor(Config config, Query query) {
        logger.infof("Maven scanner executing for query %s.%s", query.fileType(), query.symbol());

        List<Result> results = executeSingleQuery(config, query);

        logger.debugf("Found %d matches for query %s.%s ", results.size(), query.fileType(), query.symbol());

        logger.infof("Maven scanner completed. Total matches found: %d", results.size());
        return results;
    }

    @Override
    public String getScannerType() {
        return "maven";
    }

    @Override
    public boolean supports(Query query) {
        // Check the configuration to see if this query should use the Maven scanner
        String symbol = query.symbol();
        String fileType = query.fileType();
        return (fileType.contains("pom") && symbol.contains("dependency")
                || fileType.equals("pom") && symbol.equals("dependencies")
                || fileType.equals("pom") && (symbol.equals(FRAMEWORK) || symbol.equals(FRAMEWORK_VERSION)
                        || symbol.equals(JAVA_VERSION)));
    }

    private List<Result> executeSingleQuery(Config config, Query query) {
        List<Result> results = new ArrayList<>();

        logger.infof("Executing Maven query: %s", query);

        // Find the pom.xml path
        Path pomPath = Paths.get(config.appPath(), "pom.xml");

        if (query.symbol().equals(FRAMEWORK) || query.symbol().equals(FRAMEWORK_VERSION)) {
            return frameworkResults(config, query, pomPath);
        }
        if (query.symbol().equals(JAVA_VERSION)) {
            return javaVersionResults(config, query, pomPath);
        }

        // No GAVs defined, so let find all the dependencies
        if (query.keyValues().isEmpty()) {
            List<Dependency> dependencies = findDependencies(pomPath.toString());
            dependencies.forEach(l -> {
                var g = l.getGroupId();
                var a = l.getArtifactId();
                var v = l.getVersion();
                var il = l.getLocation("");
                var result = String.format("Dependency found: %s in file:\n %s, at line: %d and position: %d",
                        String.format("%s:%s:%s", g, a, v), il.getSource().getLocation(), il.getLineNumber(),
                        il.getColumnNumber());
                results.add(new Result("", "maven", result));
            });
        } else {
            MavenGav mvnGav = getMavenGav(query.keyValues().get("gavs"));
            // Extract dependency search criteria
            String groupId = mvnGav.groupId();
            String artifactId = mvnGav.artifactId();
            String version = mvnGav.version();

            Optional<InputLocation> loc = findDependencyLocation(pomPath.toString(), groupId, artifactId, version);
            if (loc.isPresent()) {
                InputLocation il = loc.get();
                // The il.getSource().getModelId() returns the ID of the artifact within the model BUT not the artifact that we are looking for !
                var result = String.format("Dependency: %s found in file:\n %s\nat line: %d and position: %d",
                        formatGav(groupId, artifactId, version), il.getSource().getLocation(), il.getLineNumber(),
                        il.getColumnNumber());
                results.add(new Result("", "maven", result));
            }
        }

        return results;
    }

    /**
     * Results of the queries pom.framework (the frameworks used and their declaration) and pom.framework.version (the
     * frameworks used with their version). The key 'name' filters the framework, e.g. pom.framework is 'spring-boot'.
     * <p>
     * pom.framework: "spring-boot | pom.xml:13 | parent org.springframework.boot:spring-boot-starter-parent:3.5.3"
     * <br>
     * pom.framework.version: "spring-boot:3.5.3 | pom.xml:13 | parent
     * org.springframework.boot:spring-boot-starter-parent:3.5.3"
     */
    private List<Result> frameworkResults(Config config, Query query, Path pomPath) {
        Optional<Model> rawModel = readRawModel(pomPath);
        if (rawModel.isEmpty()) {
            return List.of();
        }
        FrameworkDetector detector = new FrameworkDetector(rawModel.get(), buildEffectiveModel(pomPath).orElse(null));

        String name = query.keyValues().get("name");
        List<FrameworkDetector.Framework> frameworks;
        if (name == null || name.isBlank()) {
            frameworks = detector.detect();
        } else {
            frameworks = detector.detect(name.trim().toLowerCase()).map(List::of).orElse(List.of());
            if (!FrameworkDetector.FRAMEWORKS.contains(name.trim().toLowerCase())) {
                logger.warnf("Unknown framework '%s': use one of %s", name, FrameworkDetector.FRAMEWORKS);
            }
        }

        boolean withVersion = query.symbol().equals(FRAMEWORK_VERSION);
        List<Result> results = new ArrayList<>();
        for (FrameworkDetector.Framework f : frameworks) {
            String framework = withVersion ? f.name() + ":" + Objects.requireNonNullElse(f.version(), UNKNOWN_VERSION)
                    : f.name();
            String result = String.format("%s | %s | %s", framework, location(config, pomPath, f.location()),
                    f.declaration());
            results.add(new Result(query.fileType() + "-" + query.symbol(), getScannerType(), result));
        }
        return results;
    }

    /**
     * Result of the query pom.java.version: the Java level the project compiles for, see {@link JavaVersionDetector}.
     * The key 'version' filters the level, e.g. pom.java.version is '21'.
     * <p>
     * "21 | pom.xml:20 | property maven.compiler.release=${java.version} → java.version=21"
     * <br>
     * "unknown | pom.xml | not set (Maven default)"
     */
    private List<Result> javaVersionResults(Config config, Query query, Path pomPath) {
        Optional<Model> rawModel = readRawModel(pomPath);
        if (rawModel.isEmpty()) {
            return List.of();
        }
        Optional<ModelBuildingResult> built = buildModelResult(pomPath);
        // The raw models of the project and of its parents, without the super POM (model id "")
        List<Model> lineage = built
                .map(r -> r.getModelIds().stream().filter(id -> !id.isEmpty()).map(r::getRawModel)
                        .filter(Objects::nonNull).toList())
                .filter(models -> !models.isEmpty())
                .orElse(List.of(rawModel.get()));
        Model effectiveModel = built.map(ModelBuildingResult::getEffectiveModel).orElse(null);
        JavaVersion javaVersion = new JavaVersionDetector(lineage, effectiveModel,
                l -> location(config, pomPath, l), relative(config, pomPath)).detect();

        String version = Objects.requireNonNullElse(javaVersion.version(), UNKNOWN_VERSION);
        String expected = query.keyValues().get("version");
        if (expected != null && !expected.isBlank() && !version.equals(JavaVersion.normalize(expected))) {
            return List.of();
        }
        String result = String.format("%s | %s | %s", version, javaVersion.location(), javaVersion.declaration());
        return List.of(new Result(query.fileType() + "-" + query.symbol(), getScannerType(), result));
    }

    private static String relative(Config config, Path file) {
        return Paths.get(config.appPath()).toAbsolutePath().normalize().relativize(file.toAbsolutePath().normalize())
                .toString();
    }

    /**
     * The location as {@code <file relative to the application>:<line>}, or {@code <file name>:<line>} for a pom of
     * the local repository (a parent).
     */
    private static String location(Config config, Path pomPath, InputLocation location) {
        Path file = pomPath;
        if (location != null && location.getSource() != null && location.getSource().getLocation() != null) {
            file = Paths.get(location.getSource().getLocation());
        }
        String relative = Paths.get(config.appPath()).toAbsolutePath().normalize()
                .relativize(file.toAbsolutePath().normalize()).toString();
        if (relative.startsWith("..") && file.getFileName() != null && file.toString().endsWith(".pom")) {
            relative = file.getFileName().toString();
        }
        return location == null ? relative : relative + ":" + location.getLineNumber();
    }

    /**
     * The model of the pom.xml as written (properties not resolved), with the locations (file, line) of its elements.
     */
    private Optional<Model> readRawModel(Path pomPath) {
        if (!Files.isRegularFile(pomPath)) {
            logger.warnf("No pom.xml found: %s", pomPath);
            return Optional.empty();
        }
        InputSource source = new InputSource();
        source.setLocation(pomPath.toAbsolutePath().normalize().toString());
        try (InputStream in = Files.newInputStream(pomPath)) {
            return Optional.of(new MavenXpp3ReaderEx().read(in, false, source));
        } catch (Exception e) {
            logger.warnf("Could not read the pom.xml %s: %s", pomPath, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * The effective model of the pom.xml (parent, imported BOMs and properties resolved), empty when it cannot be
     * built, e.g. offline and the parent or a BOM is not in the local repository.
     */
    private Optional<Model> buildEffectiveModel(Path pomPath) {
        return buildModelResult(pomPath).map(ModelBuildingResult::getEffectiveModel);
    }

    /**
     * The result of the building of the effective model: the effective model and the raw models of the project and of
     * its parents (lineage). Empty when it cannot be built.
     */
    private Optional<ModelBuildingResult> buildModelResult(Path pomPath) {
        modelBuilder = new DefaultModelBuilderFactory().newInstance();
        DefaultModelBuildingRequest req = new DefaultModelBuildingRequest();
        req.setProcessPlugins(false);
        req.setPomFile(pomPath.toFile());
        req.setValidationLevel(ModelBuildingRequest.VALIDATION_LEVEL_MINIMAL);
        req.setSystemProperties(System.getProperties());
        req.setLocationTracking(true);
        req.setModelResolver(new RepositoryModelResolver(localRepository, offline));
        try {
            return Optional.ofNullable(modelBuilder.build(req));
        } catch (Exception e) {
            logger.warnf("Could not build the effective model of %s, the versions are read from the pom.xml: %s", pomPath,
                    e.getMessage());
            return Optional.empty();
        }
    }

    private List<Dependency> findDependencies(String pomPath) {
        modelBuilder = new DefaultModelBuilderFactory().newInstance();
        ModelBuildingResult result = buildModel(pomPath);

        List<Dependency> dependencies = searchDependencies(result.getEffectiveModel());

        // If not found with effective model, try with raw model to BOM's case
        /*
         * if (dependencies.isEmpty()) {
         * dependencies = searchDependencies(result.getRawModel());
         * }
         */

        return dependencies;
    }

    private List<Dependency> searchDependencies(Model model) {
        List<Dependency> dependencies = new ArrayList<>();
        if (model.getDependencies() != null) {
            dependencies.addAll(model.getDependencies());
        }
        /*
         * if (model.getDependencyManagement() != null) {
         * dependencies.addAll(model.getDependencyManagement().getDependencies());
         * }
         */
        return dependencies;
    }

    public Optional<InputLocation> findDependencyLocation(String pomPath, String groupId, String artifactId,
            String version) {
        modelBuilder = new DefaultModelBuilderFactory().newInstance();
        ModelBuildingResult result = buildModel(pomPath);

        // First try with effective model (current behavior)
        Optional<InputLocation> location = searchDependency(result.getEffectiveModel(), pomPath, groupId, artifactId,
                version, true);

        // If not found with effective model, try with raw model to BOM's case
        if (!location.isPresent()) {
            location = searchDependency(result.getRawModel(), pomPath, groupId, artifactId, version, false);
        }

        return location;
    }

    public Optional<InputLocation> searchDependency(Model model, String pomPath, String groupId, String artifactId,
            String version, boolean isEffectiveModel) {

        if (model.getDependencies() != null) {
            //printDependencies(model.getDependencies());
            Optional<Dependency> dep = model.getDependencies().stream()
                    .filter(d -> matchesGav(d, groupId, artifactId, version, model, isEffectiveModel)).findFirst();

            if (dep.isPresent()) {
                // Found it!
                logger.debugf("Dep groupId location: %s", dep.get().getLocation("groupId"));
                logger.debugf("Dep artifactId location: %s", dep.get().getLocation("artifactId"));
                logger.debugf("Dep version location: %s", dep.get().getLocation("version"));
                logger.debugf("Dep location: %s", dep.get().getLocation(""));
                return Optional.ofNullable(dep.get().getLocation(""));
            }
        }

        if (model.getDependencyManagement() != null) {
            Optional<Dependency> dep = model.getDependencyManagement().getDependencies().stream()
                    .filter(d -> matchesGav(d, groupId, artifactId, version, model, isEffectiveModel)).findFirst();

            if (dep.isPresent()) {
                // Found it!
                return Optional.ofNullable(dep.get().getLocation(""));
            }
        }

        Parent p = model.getParent();
        if (p != null) {
            // If the GAV has not been found within the parent tag, then we will search about it within the parent pom: dependencies, dependencyManagement
            String parentRelativePath = p.getRelativePath();
            if (parentRelativePath != "") {
                String parentPomPath = Paths.get(new File(pomPath).getParent(), parentRelativePath).toString();
                return searchDependency(buildModel(parentPomPath).getEffectiveModel(), parentPomPath, groupId,
                        artifactId, version, true);
            } else {
                // GAV is defined part of the pom parent section
                if (matchesGav(p, groupId, artifactId, version, model, isEffectiveModel)) {
                    return Optional.ofNullable(p.getLocation(""));
                } else {
                    return Optional.empty();
                }
            }
        }

        return Optional.empty();
    }

    /**
     * Extract the gav
     *
     * @param gavs The string of the gav definition: groupId:artifactId:(version)
     * @return the MavenGav
     */
    private MavenGav getMavenGav(String gavs) {
        String[] parts = gavs.split(":");

        if (parts.length < 2) {
            throw new IllegalArgumentException(
                    "Invalid format for 'gavs'. 'groupId:artifactId[:version]' expected. Received: " + gavs);
        }

        String groupId = parts[0];
        String artifactId = parts[1];
        String version = parts.length > 2 ? parts[2] : "";

        return new MavenGav(groupId, artifactId, version);
    }

    /**
     * Matches a dependency GAV against the search criteria, handling both effective and raw models
     */
    private boolean matchesGav(Dependency dependency, String groupId, String artifactId, String version, Model model,
            boolean isEffectiveModel) {
        return matchesArtifact(dependency.getGroupId(), dependency.getArtifactId(), dependency.getVersion(), groupId,
                artifactId, version, model, isEffectiveModel);
    }

    /**
     * Matches a parent GAV against the search criteria, handling both effective and raw models
     */
    private boolean matchesGav(Parent parent, String groupId, String artifactId, String version, Model model,
            boolean isEffectiveModel) {
        return matchesArtifact(parent.getGroupId(), parent.getArtifactId(), parent.getVersion(), groupId, artifactId,
                version, model, isEffectiveModel);
    }

    /**
     * Common logic for matching artifacts (dependencies or parents) against search criteria
     */
    private boolean matchesArtifact(String artifactGroupId, String artifactArtifactId, String artifactVersion,
            String searchGroupId, String searchArtifactId, String searchVersion, Model model,
            boolean isEffectiveModel) {
        String resolvedGroupId = artifactGroupId;
        String resolvedArtifactId = artifactArtifactId;
        String resolvedVersion = artifactVersion;

        // For raw model, resolve properties to match against the search criteria
        if (!isEffectiveModel) {
            resolvedGroupId = resolveProperty(resolvedGroupId, model);
            resolvedArtifactId = resolveProperty(resolvedArtifactId, model);
            resolvedVersion = resolveProperty(resolvedVersion, model);
        }

        // Check if groupId OR artifactId match
        if (!searchGroupId.equals(resolvedGroupId) || !searchArtifactId.equals(resolvedArtifactId)) {
            return false;
        }

        // Check version if specified
        boolean hasSearchVersion = (searchVersion != null && !searchVersion.isEmpty());
        if (!hasSearchVersion) {
            return true; // Match without version check
        } else {
            return searchVersion.equals(resolvedVersion);
        }
    }

    private ModelBuildingResult buildModel(String pomPath) {
        RepositoryModelResolver repositoryModelResolver = new RepositoryModelResolver(localRepository, offline);
        DefaultModelBuildingRequest req = new DefaultModelBuildingRequest();
        req.setProcessPlugins(false);
        req.setPomFile(new File(pomPath));
        req.setValidationLevel(ModelBuildingRequest.VALIDATION_LEVEL_MINIMAL);
        req.setSystemProperties(System.getProperties());
        req.setLocationTracking(true);
        req.setModelResolver(repositoryModelResolver);

        ModelBuildingResult result = null;
        try {
            return modelBuilder.build(req);
        } catch (Exception e) {
            logger.error("Could not build effective model: " + e.getMessage());
            e.printStackTrace();
        }
        return result;
    }

    /**
     * Resolves property placeholders in a given value using the model's properties
     */
    private String resolveProperty(String value, Model model) {
        if (value == null || !value.contains("${")) {
            return value;
        }

        String resolved = value;
        Properties properties = model.getProperties();

        // Simple property resolution - replace ${property.name} with actual value
        for (Map.Entry<Object, Object> property : properties.entrySet()) {
            String propertyName = (String) property.getKey();
            String propertyValue = (String) property.getValue();
            String placeholder = "${" + propertyName + "}";

            if (resolved.contains(placeholder)) {
                resolved = resolved.replace(placeholder, propertyValue);
            }
        }

        return resolved;
    }

    public String formatGav(String groupId, String artifactId, String version) {
        if (groupId == null || artifactId == null) {
            throw new IllegalArgumentException("GroupId and ArtifactId cannot be null.");
        }

        List<String> parts = new ArrayList<>();
        parts.add(groupId);
        parts.add(artifactId);

        if (version != null && !version.isEmpty()) {
            parts.add(version);
        }

        return String.join(":", parts);
    }

}