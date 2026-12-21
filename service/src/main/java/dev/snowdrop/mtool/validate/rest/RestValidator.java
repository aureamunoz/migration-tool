package dev.snowdrop.mtool.validate.rest;

import dev.snowdrop.mtool.model.java.JavaTypeDeclaration;
import dev.snowdrop.mtool.model.validate.ValidationReport;
import dev.snowdrop.mtool.model.validate.ValidationResult;
import dev.snowdrop.mtool.model.validate.ValidationResult.Status;
import dev.snowdrop.mtool.model.validate.ValidationRule;
import dev.snowdrop.mtool.model.validate.rest.RestEndpoint;
import dev.snowdrop.mtool.model.validate.rest.RestParameter;
import dev.snowdrop.mtool.project.ApplicationConfig;
import dev.snowdrop.mtool.project.ProjectFiles;
import dev.snowdrop.mtool.scanner.analyzer.JavaAnalyzer;
import dev.snowdrop.mtool.validate.Validator;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Validates the REST layer of a migration by comparing the HTTP endpoints of the original
 * Spring project with the endpoints of the migrated Quarkus project.
 *
 * <p>
 * Endpoints are matched by HTTP method and path template (path variable names are ignored for
 * the match). For each pair it compares path, query, header and cookie parameters, the request
 * body type, the response type and the media types.
 * </p>
 *
 * <p>
 * Sources generated in {@code target/generated-sources} (or {@code build/generated/sources}) are read
 * too, since openapi-generator puts the mapped interfaces there. Endpoint paths get the prefix of
 * {@code quarkus.rest.path} or {@code spring.mvc.servlet.path} from {@code application.properties} or
 * {@code application.yaml}.
 * The context path ({@code server.servlet.context-path}, {@code quarkus.http.root-path}) is ignored.
 * </p>
 *
 * <p>
 * It reports a WARNING, not a FAILED, when the check cannot be decided from the declarations:
 * a raw {@code Response} return type, a path built from a constant, or a Spring mapping that
 * accepts every HTTP method. Compilation is checked by the project-setup validator.
 * </p>
 */
public class RestValidator implements Validator {

    private static final Logger logger = Logger.getLogger(RestValidator.class);

    private static final String JSON = "application/json";
    private static final String HTML = "text/html";

    /** Wrappers whose type argument is the real body type. */
    private static final Pattern BODY_WRAPPER = Pattern.compile(
            "^(ResponseEntity|RestResponse|Uni|Mono|CompletionStage|CompletableFuture)<(.+)>$");

    /** Return types that do not tell which body is sent. */
    private static final Set<String> UNTYPED_RESPONSES = Set.of(
            "Response", "RestResponse", "ResponseEntity", "?", "Object");

    /** Generated source folders of Maven and Gradle. */
    private static final List<String> GENERATED_SOURCES = List.of("target/generated-sources", "build/generated/sources");

    /** Properties that add a prefix to every endpoint path, the first one set wins. */
    private static final List<String> BASE_PATH_PROPERTIES = List.of(
            "quarkus.rest.path", "quarkus.resteasy-reactive.path", "quarkus.resteasy.path", "spring.mvc.servlet.path");

    private static final Map<String, String> BOXED = Map.of(
            "long", "Long", "int", "Integer", "short", "Short", "byte", "Byte",
            "boolean", "Boolean", "double", "Double", "float", "Float", "char", "Character");

    private final JavaAnalyzer analyzer;
    private final Path springProjectPath;
    private final RestEndpointExtractor extractor = new RestEndpointExtractor();

    public RestValidator(JavaAnalyzer analyzer, Path springProjectPath) {
        this.analyzer = analyzer;
        this.springProjectPath = springProjectPath;
    }

    @Override
    public String name() {
        return "rest";
    }

    @Override
    public ValidationReport validate(Path quarkusProjectPath) {
        ValidationReport report = new ValidationReport(name());

        logger.infof("Analyzing Spring project: %s", springProjectPath);
        RestEndpointExtractor.Extraction springExtraction = extract(springProjectPath);
        logger.infof("Analyzing Quarkus project: %s", quarkusProjectPath);
        RestEndpointExtractor.Extraction quarkusExtraction = extract(quarkusProjectPath);
        List<RestEndpoint> spring = springExtraction.endpoints();
        List<RestEndpoint> quarkus = quarkusExtraction.endpoints();
        logger.infof("Found %d Spring endpoints, %d Quarkus endpoints", spring.size(), quarkus.size());

        reportMissingSources("Spring", springProjectPath, springExtraction, report);
        reportMissingSources("Quarkus", quarkusProjectPath, quarkusExtraction, report);
        validateResourceCount(spring, quarkus, report);
        reportUnresolved("Spring", spring, report);
        reportUnresolved("Quarkus", quarkus, report);
        reportRoutesInCode("Spring", springExtraction, report);
        validateEndpoints(resolved(spring), resolved(quarkus), quarkusExtraction.routesInCode(), report);

        return report;
    }

    private RestEndpointExtractor.Extraction extract(Path projectPath) {
        List<JavaTypeDeclaration> types = new ArrayList<>(analyzer.extractTypes(projectPath));
        for (String folder : GENERATED_SOURCES) {
            Path generated = projectPath.resolve(folder);
            if (Files.isDirectory(generated)) {
                types.addAll(analyzer.extractTypes(generated));
            }
        }
        // a controller stub of the tests is not an endpoint of the application
        types.removeIf(t -> isTest(t.sourcePath(), projectPath));
        return extractor.extract(types, basePath(projectPath));
    }

    /** Excludes {@code src/test} relative to the project root, so a root that itself lives under a test dir still works. */
    private static boolean isTest(String file, Path root) {
        if (file == null) {
            return false;
        }
        String path = file.replace('\\', '/');
        String base = root.toString().replace('\\', '/');
        if (path.startsWith(base)) {
            path = path.substring(base.length());
        }
        return ("/" + path).contains("/src/test/");
    }

    /**
     * The endpoint path prefix set in {@code application.properties} or {@code application.yaml}/{@code .yml}
     * of {@code src/main/resources}, or "". YAML wins, as in {@link ApplicationConfig}.
     */
    static String basePath(Path projectPath) {
        ApplicationConfig config = ProjectFiles.scan(projectPath).applicationConfig();
        for (String key : BASE_PATH_PROPERTIES) {
            // a value with ${...} expressions is not resolved
            Optional<String> value = config.get(key).filter(v -> !v.contains("${"));
            if (value.isPresent()) {
                return value.get().trim();
            }
        }
        return "";
    }

    /**
     * Warns when endpoints can be hidden: a REST class implements a type that is not in the project,
     * or the build generates sources that were not generated yet.
     */
    private void reportMissingSources(String side, Path projectPath, RestEndpointExtractor.Extraction extraction,
            ValidationReport report) {
        List<String> messages = new ArrayList<>();
        if (usesOpenApiGenerator(projectPath)
                && GENERATED_SOURCES.stream().noneMatch(f -> Files.isDirectory(projectPath.resolve(f)))) {
            messages.add("the build uses openapi-generator but the generated sources are missing:"
                    + " run 'mvn generate-sources' and validate again");
        }
        if (!extraction.missingContracts().isEmpty()) {
            messages.add("endpoints declared in types outside the project are not seen: "
                    + String.join(", ", extraction.missingContracts()));
        }
        if (!messages.isEmpty()) {
            report.add(new ValidationResult(
                    new ValidationRule(side + " sources complete", "Every type that declares endpoints is found"),
                    Status.WARNING, String.join("; ", messages)));
        }
    }

    private static boolean usesOpenApiGenerator(Path projectPath) {
        for (String buildFile : List.of("pom.xml", "build.gradle", "build.gradle.kts")) {
            Path file = projectPath.resolve(buildFile);
            try {
                if (Files.isRegularFile(file) && Files.readString(file).contains("openapi-generator")) {
                    return true;
                }
            } catch (IOException e) {
                logger.warnf("Cannot read %s: %s", file, e.getMessage());
            }
        }
        return false;
    }

    private static List<RestEndpoint> resolved(List<RestEndpoint> endpoints) {
        return endpoints.stream().filter(RestEndpoint::pathResolved).toList();
    }

    // --- Rules ---

    private void validateResourceCount(List<RestEndpoint> spring, List<RestEndpoint> quarkus,
            ValidationReport report) {
        long springCount = RestEndpointExtractor.countResources(spring);
        long quarkusCount = RestEndpointExtractor.countResources(quarkus);
        ValidationRule rule = new ValidationRule("REST resource count",
                "Number of REST classes matches between Spring and Quarkus");

        if (springCount == quarkusCount) {
            report.add(new ValidationResult(rule, Status.PASSED,
                    String.format("%d REST classes in both projects", springCount)));
        } else {
            // classes can be merged or split during a migration: the endpoint checks decide
            report.add(new ValidationResult(rule, Status.WARNING,
                    String.format("Spring has %d REST classes, Quarkus has %d", springCount, quarkusCount)));
        }
    }

    private void reportUnresolved(String side, List<RestEndpoint> endpoints, ValidationReport report) {
        List<String> unresolved = endpoints.stream()
                .filter(e -> !e.pathResolved())
                .map(e -> e.httpMethod() + " " + e.path() + " (" + e.location() + ")")
                .toList();
        if (!unresolved.isEmpty()) {
            report.add(new ValidationResult(
                    new ValidationRule(side + " unresolved paths", "Endpoint paths are string literals"),
                    Status.WARNING,
                    "Cannot resolve the path constant, endpoint not compared: " + String.join(", ", unresolved)));
        }
    }

    private static void reportRoutesInCode(String side, RestEndpointExtractor.Extraction extraction,
            ValidationReport report) {
        if (!extraction.routesInCode().isEmpty()) {
            report.add(new ValidationResult(
                    new ValidationRule(side + " routes in code", "Every endpoint is declared with annotations"),
                    Status.WARNING,
                    "Routes registered in code are not compared: " + String.join(", ", extraction.routesInCode())));
        }
    }

    /**
     * @param quarkusRoutesInCode Quarkus classes that register routes in code: a Spring endpoint
     *        missing from the annotations may be there, so it is a warning
     */
    private void validateEndpoints(List<RestEndpoint> spring, List<RestEndpoint> quarkus,
            List<String> quarkusRoutesInCode, ValidationReport report) {
        Map<String, RestEndpoint> quarkusByKey = new LinkedHashMap<>();
        for (RestEndpoint endpoint : quarkus) {
            quarkusByKey.putIfAbsent(key(endpoint.httpMethod(), endpoint.path()), endpoint);
        }

        Set<String> matchedQuarkusKeys = new LinkedHashSet<>();
        // missing for sure, and missing from the annotations but maybe registered in code
        List<String> missing = new ArrayList<>();
        List<String> maybeInCode = new ArrayList<>();

        for (RestEndpoint springEndpoint : spring) {
            List<String> keys = candidateKeys(springEndpoint, quarkusByKey.keySet());
            if (keys.isEmpty()) {
                List<String> otherVerbs = verbsOnPath(springEndpoint.path(), quarkusByKey.keySet());
                if (!otherVerbs.isEmpty()) {
                    // the path is declared with annotations, with another verb: not a route registered in code
                    missing.add(describe(springEndpoint) + " (Quarkus has " + String.join(", ", otherVerbs)
                            + " on this path)");
                } else if (quarkusRoutesInCode.isEmpty()) {
                    missing.add(describe(springEndpoint));
                } else {
                    maybeInCode.add(describe(springEndpoint));
                }
                continue;
            }
            matchedQuarkusKeys.addAll(keys);
            compareEndpoint(springEndpoint, quarkusByKey.get(keys.get(0)), keys, report);
        }

        ValidationRule rule = new ValidationRule("All endpoints migrated", "Every Spring endpoint exists in Quarkus");
        List<String> messages = new ArrayList<>();
        if (!missing.isEmpty()) {
            messages.add(String.format("%d of %d Spring endpoints missing in Quarkus: %s",
                    missing.size(), spring.size(), String.join(", ", missing)));
        }
        if (!maybeInCode.isEmpty()) {
            messages.add(String.format("%d of %d Spring endpoints not found in Quarkus annotations: %s."
                    + " Check the routes registered in code by %s",
                    maybeInCode.size(), spring.size(), String.join(", ", maybeInCode),
                    String.join(", ", quarkusRoutesInCode)));
        }
        if (messages.isEmpty()) {
            report.add(new ValidationResult(rule, Status.PASSED,
                    String.format("All %d Spring endpoints found in Quarkus", spring.size())));
        } else {
            report.add(new ValidationResult(rule, missing.isEmpty() ? Status.WARNING : Status.FAILED,
                    String.join(". ", messages)));
        }

        List<String> extra = quarkusByKey.entrySet().stream()
                .filter(e -> !matchedQuarkusKeys.contains(e.getKey()))
                .map(e -> describe(e.getValue()))
                .toList();
        if (!extra.isEmpty()) {
            report.add(new ValidationResult(
                    new ValidationRule("No extra endpoints", "Quarkus exposes no endpoint that Spring did not have"),
                    Status.WARNING,
                    "Endpoints only in Quarkus: " + String.join(", ", extra)));
        }
    }

    /**
     * Keys of the Quarkus endpoints that a Spring endpoint maps to. A Spring {@code @RequestMapping}
     * without {@code method} accepts every verb, so it matches every Quarkus verb on the same path.
     */
    private static List<String> candidateKeys(RestEndpoint springEndpoint, Set<String> quarkusKeys) {
        if (!RestEndpoint.ANY_METHOD.equals(springEndpoint.httpMethod())) {
            String key = key(springEndpoint.httpMethod(), springEndpoint.path());
            return quarkusKeys.contains(key) ? List.of(key) : List.of();
        }
        String pathSuffix = " " + templateOf(springEndpoint.path());
        return quarkusKeys.stream().filter(k -> k.endsWith(pathSuffix)).toList();
    }

    /** The verbs that Quarkus declares on the same path template. */
    private static List<String> verbsOnPath(String path, Set<String> quarkusKeys) {
        String pathSuffix = " " + templateOf(path);
        return quarkusKeys.stream()
                .filter(k -> k.endsWith(pathSuffix))
                .map(k -> k.substring(0, k.indexOf(' ')))
                .toList();
    }

    private void compareEndpoint(RestEndpoint spring, RestEndpoint quarkus, List<String> matchedKeys,
            ValidationReport report) {
        List<String> failures = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        if (RestEndpoint.ANY_METHOD.equals(spring.httpMethod())) {
            warnings.add("Spring accepts every HTTP method, Quarkus only "
                    + matchedKeys.stream().map(k -> k.substring(0, k.indexOf(' '))).collect(Collectors.joining(", ")));
        }
        compareParameters(spring, quarkus, failures, warnings, notes);
        compareBody(spring, quarkus, failures);
        compareResponse(spring, quarkus, failures, warnings, notes);
        compareMediaTypes("produces", effectiveProduces(spring), effectiveProduces(quarkus),
                spring.produces().isEmpty() || quarkus.produces().isEmpty(), failures, warnings);
        if (spring.requestBodyType() != null) {
            compareMediaTypes("consumes", withDefault(spring.consumes(), JSON), withDefault(quarkus.consumes(), JSON),
                    spring.consumes().isEmpty() || quarkus.consumes().isEmpty(), failures, warnings);
        }

        ValidationRule rule = new ValidationRule(
                quarkus.httpMethod() + " " + spring.path(), "Endpoint contract matches");
        String where = spring.location() + " -> " + quarkus.location();
        String detail = notes.isEmpty() ? "" : " (" + String.join("; ", notes) + ")";
        if (!failures.isEmpty()) {
            List<String> all = new ArrayList<>(failures);
            all.addAll(warnings);
            report.add(new ValidationResult(rule, Status.FAILED, where + ": " + String.join("; ", all) + detail));
        } else if (!warnings.isEmpty()) {
            report.add(new ValidationResult(rule, Status.WARNING, where + ": " + String.join("; ", warnings) + detail));
        } else {
            report.add(new ValidationResult(rule, Status.PASSED, where + ": endpoint validated" + detail));
        }
    }

    /**
     * Compares parameters by kind and name. When one side binds request values to an object
     * (model attribute, {@code @BeanParam}), its query parameters are not all known, so a query
     * parameter found on one side only is not reported.
     */
    private static void compareParameters(RestEndpoint spring, RestEndpoint quarkus,
            List<String> failures, List<String> warnings, List<String> notes) {
        Map<String, RestParameter> springParams = byKindAndName(spring.parameters());
        Map<String, RestParameter> quarkusParams = byKindAndName(quarkus.parameters());
        boolean open = spring.openParameters() || quarkus.openParameters();
        boolean skippedOpen = false;

        for (Map.Entry<String, RestParameter> entry : springParams.entrySet()) {
            RestParameter springParam = entry.getValue();
            RestParameter quarkusParam = quarkusParams.get(entry.getKey());
            String label = springParam.kind().name().toLowerCase() + " param '" + springParam.name() + "'";
            if (quarkusParam == null) {
                if (open && springParam.kind() == RestParameter.Kind.QUERY) {
                    skippedOpen = true;
                } else {
                    failures.add("missing " + label);
                }
            } else if (springParam.type() != null && quarkusParam.type() != null
                    && !Objects.equals(normalizeParamType(springParam.type()), normalizeParamType(quarkusParam.type()))) {
                failures.add(String.format("%s type %s -> %s", label, springParam.type(), quarkusParam.type()));
            }
        }
        for (Map.Entry<String, RestParameter> entry : quarkusParams.entrySet()) {
            if (!springParams.containsKey(entry.getKey())) {
                RestParameter p = entry.getValue();
                if (open && p.kind() == RestParameter.Kind.QUERY) {
                    skippedOpen = true;
                } else {
                    warnings.add("extra " + p.kind().name().toLowerCase() + " param '" + p.name() + "'");
                }
            }
        }
        if (open) {
            notes.add(skippedOpen
                    ? "query and form params bound to an object are not compared"
                    : "some params are bound to an object");
        }
    }

    private static Map<String, RestParameter> byKindAndName(List<RestParameter> parameters) {
        Map<String, RestParameter> map = new LinkedHashMap<>();
        for (RestParameter p : parameters) {
            // header names are case-insensitive in HTTP
            String name = p.kind() == RestParameter.Kind.HEADER ? p.name().toLowerCase() : p.name();
            map.putIfAbsent(p.kind() + ":" + name, p);
        }
        return map;
    }

    private static void compareBody(RestEndpoint spring, RestEndpoint quarkus, List<String> failures) {
        String springBody = normalizeType(spring.requestBodyType());
        String quarkusBody = normalizeType(quarkus.requestBodyType());
        if (!Objects.equals(springBody, quarkusBody)) {
            failures.add(String.format("request body %s -> %s",
                    Objects.requireNonNullElse(spring.requestBodyType(), "none"),
                    Objects.requireNonNullElse(quarkus.requestBodyType(), "none")));
        }
    }

    private static void compareResponse(RestEndpoint spring, RestEndpoint quarkus,
            List<String> failures, List<String> warnings, List<String> notes) {
        if (spring.view() && quarkus.view()) {
            // which template and which data: checked by the ui validator
            notes.add("renders a view");
            return;
        }
        String springType = responseBodyType(spring.returnType());
        String quarkusType = responseBodyType(quarkus.returnType());
        if (spring.view() != quarkus.view()) {
            String otherType = spring.view() ? quarkusType : springType;
            String message = String.format("response %s -> %s", describeResponse(spring), describeResponse(quarkus));
            if (otherType != null) {
                // a page on one side, a typed body on the other
                failures.add(message);
            } else {
                // e.g. a view name -> a raw Response that may render a template or redirect
                warnings.add("cannot compare " + message);
            }
            return;
        }
        if (springType == null && quarkusType == null) {
            return;
        }
        if (springType == null || quarkusType == null) {
            // e.g. ResponseEntity<Todo> -> Response: the entity is only known from the method body
            warnings.add(String.format("cannot compare response %s -> %s",
                    describeResponse(spring), describeResponse(quarkus)));
        } else if (!springType.equals(quarkusType)) {
            failures.add(String.format("response type %s -> %s", spring.returnType(), quarkus.returnType()));
        }
    }

    /**
     * Compares media types after defaults are applied. A difference is a failure when both sides
     * declare their media types, and a warning when one side relies on the default.
     */
    private static void compareMediaTypes(String label, Set<String> spring, Set<String> quarkus, boolean usesDefault,
            List<String> failures, List<String> warnings) {
        if (spring.equals(quarkus)) {
            return;
        }
        String message = String.format("%s %s -> %s", label, spring, quarkus);
        if (usesDefault) {
            warnings.add(message + " (one side uses the default)");
        } else {
            failures.add(message);
        }
    }

    /**
     * Media types an endpoint produces when none is declared: HTML for a view, JSON otherwise
     * (the default of Spring MVC with Jackson and of Quarkus REST).
     */
    private static Set<String> effectiveProduces(RestEndpoint endpoint) {
        return withDefault(endpoint.produces(), endpoint.view() ? HTML : JSON);
    }

    private static Set<String> withDefault(Set<String> mediaTypes, String defaultType) {
        return mediaTypes.isEmpty() ? Set.of(defaultType) : mediaTypes;
    }

    private static String describeResponse(RestEndpoint endpoint) {
        return endpoint.view() ? "view (" + endpoint.returnType() + ")" : endpoint.returnType();
    }

    // --- Normalization ---

    /** {@code METHOD /path/{}/x}: the match ignores the names of path variables. */
    private static String key(String httpMethod, String path) {
        return httpMethod + " " + templateOf(path);
    }

    private static String templateOf(String path) {
        return path.replaceAll("\\{[^}]*}", "{}");
    }

    private static String describe(RestEndpoint endpoint) {
        return endpoint.httpMethod() + " " + endpoint.path() + " (" + endpoint.location() + ")";
    }

    /**
     * A parameter type: {@code Optional<Integer>} is the same request param as {@code Integer}.
     * Response types keep their {@code Optional}.
     */
    static String normalizeParamType(String type) {
        String t = normalizeType(type);
        if (t != null && t.startsWith("Optional<") && t.endsWith(">")) {
            return normalizeType(t.substring("Optional<".length(), t.length() - 1));
        }
        return t;
    }

    /**
     * The body type a return type stands for, or null when it cannot be known from the signature.
     */
    static String responseBodyType(String returnType) {
        String type = normalizeType(returnType);
        if (type == null) {
            return "void";
        }
        Set<String> seen = new LinkedHashSet<>();
        while (seen.add(type)) {
            var m = BODY_WRAPPER.matcher(type);
            if (m.matches()) {
                type = m.group(2);
            }
        }
        if (UNTYPED_RESPONSES.contains(type)) {
            return null;
        }
        if ("Void".equals(type)) {
            return "void";
        }
        return type.replaceFirst("^Flux<", "Multi<");
    }

    /**
     * Removes packages, type annotations and spaces, and boxes primitives so that {@code long} and {@code Long} match.
     */
    static String normalizeType(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        // type-use annotations such as List<@Valid PetDto> do not change the type
        String t = type.replaceAll("@[\\w.]+(\\([^)]*\\))?", "")
                .replaceAll("\\s+", "")
                .replaceAll("\\b(?:[a-z_][\\w]*\\.)+([A-Z])", "$1");
        return BOXED.getOrDefault(t, t);
    }
}
