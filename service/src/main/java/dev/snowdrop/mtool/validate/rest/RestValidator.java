package dev.snowdrop.mtool.validate.rest;

import dev.snowdrop.mtool.model.java.JavaTypeDeclaration;
import dev.snowdrop.mtool.model.validate.ValidationReport;
import dev.snowdrop.mtool.model.validate.ValidationResult;
import dev.snowdrop.mtool.model.validate.ValidationResult.Status;
import dev.snowdrop.mtool.model.validate.ValidationRule;
import dev.snowdrop.mtool.model.validate.rest.RestEndpoint;
import dev.snowdrop.mtool.model.validate.rest.RestParameter;
import dev.snowdrop.mtool.scanner.analyzer.JavaAnalyzer;
import dev.snowdrop.mtool.validate.Validator;
import org.jboss.logging.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * It reports a WARNING, not a FAILED, when the check cannot be decided from the declarations:
 * a raw {@code Response} return type, a path built from a constant, or a Spring mapping that
 * accepts every HTTP method. Compilation is checked by the project-setup validator.
 * </p>
 */
public class RestValidator implements Validator {

    private static final Logger logger = Logger.getLogger(RestValidator.class);

    private static final String JSON = "application/json";

    /** Wrappers whose type argument is the real body type. */
    private static final Pattern BODY_WRAPPER = Pattern.compile(
            "^(ResponseEntity|RestResponse|Uni|Mono|CompletionStage|CompletableFuture)<(.+)>$");

    /** Return types that do not tell which body is sent. */
    private static final Set<String> UNTYPED_RESPONSES = Set.of(
            "Response", "RestResponse", "ResponseEntity", "?", "Object");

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
        List<RestEndpoint> spring = extract(springProjectPath);
        logger.infof("Analyzing Quarkus project: %s", quarkusProjectPath);
        List<RestEndpoint> quarkus = extract(quarkusProjectPath);
        logger.infof("Found %d Spring endpoints, %d Quarkus endpoints", spring.size(), quarkus.size());

        validateResourceCount(spring, quarkus, report);
        reportUnresolved("Spring", spring, report);
        reportUnresolved("Quarkus", quarkus, report);
        validateEndpoints(resolved(spring), resolved(quarkus), report);

        return report;
    }

    private List<RestEndpoint> extract(Path projectPath) {
        List<JavaTypeDeclaration> types = analyzer.extractTypes(projectPath);
        return extractor.extractEndpoints(types);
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

    private void validateEndpoints(List<RestEndpoint> spring, List<RestEndpoint> quarkus,
            ValidationReport report) {
        Map<String, RestEndpoint> quarkusByKey = new LinkedHashMap<>();
        for (RestEndpoint endpoint : quarkus) {
            quarkusByKey.putIfAbsent(key(endpoint.httpMethod(), endpoint.path()), endpoint);
        }

        Set<String> matchedQuarkusKeys = new LinkedHashSet<>();
        List<String> missing = new ArrayList<>();

        for (RestEndpoint springEndpoint : spring) {
            List<String> keys = candidateKeys(springEndpoint, quarkusByKey.keySet());
            if (keys.isEmpty()) {
                missing.add(describe(springEndpoint));
                continue;
            }
            matchedQuarkusKeys.addAll(keys);
            compareEndpoint(springEndpoint, quarkusByKey.get(keys.get(0)), keys, report);
        }

        ValidationRule rule = new ValidationRule("All endpoints migrated", "Every Spring endpoint exists in Quarkus");
        if (missing.isEmpty()) {
            report.add(new ValidationResult(rule, Status.PASSED,
                    String.format("All %d Spring endpoints found in Quarkus", spring.size())));
        } else {
            report.add(new ValidationResult(rule, Status.FAILED,
                    String.format("%d of %d Spring endpoints missing in Quarkus: %s",
                            missing.size(), spring.size(), String.join(", ", missing))));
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

    private void compareEndpoint(RestEndpoint spring, RestEndpoint quarkus, List<String> matchedKeys,
            ValidationReport report) {
        List<String> failures = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (RestEndpoint.ANY_METHOD.equals(spring.httpMethod())) {
            warnings.add("Spring accepts every HTTP method, Quarkus only "
                    + matchedKeys.stream().map(k -> k.substring(0, k.indexOf(' '))).collect(Collectors.joining(", ")));
        }
        compareParameters(spring, quarkus, failures, warnings);
        compareBody(spring, quarkus, failures);
        compareResponse(spring, quarkus, failures, warnings);
        compareMediaTypes("produces", spring.produces(), quarkus.produces(), true, failures, warnings);
        compareMediaTypes("consumes", spring.consumes(), quarkus.consumes(),
                spring.requestBodyType() != null, failures, warnings);

        ValidationRule rule = new ValidationRule(
                quarkus.httpMethod() + " " + spring.path(), "Endpoint contract matches");
        String where = spring.location() + " -> " + quarkus.location();
        if (!failures.isEmpty()) {
            List<String> all = new ArrayList<>(failures);
            all.addAll(warnings);
            report.add(new ValidationResult(rule, Status.FAILED, where + ": " + String.join("; ", all)));
        } else if (!warnings.isEmpty()) {
            report.add(new ValidationResult(rule, Status.WARNING, where + ": " + String.join("; ", warnings)));
        } else {
            report.add(new ValidationResult(rule, Status.PASSED, where + ": endpoint validated"));
        }
    }

    private static void compareParameters(RestEndpoint spring, RestEndpoint quarkus,
            List<String> failures, List<String> warnings) {
        Map<String, RestParameter> springParams = byKindAndName(spring.parameters());
        Map<String, RestParameter> quarkusParams = byKindAndName(quarkus.parameters());

        for (Map.Entry<String, RestParameter> entry : springParams.entrySet()) {
            RestParameter springParam = entry.getValue();
            RestParameter quarkusParam = quarkusParams.get(entry.getKey());
            String label = springParam.kind().name().toLowerCase() + " param '" + springParam.name() + "'";
            if (quarkusParam == null) {
                failures.add("missing " + label);
            } else if (!Objects.equals(normalizeType(springParam.type()), normalizeType(quarkusParam.type()))) {
                failures.add(String.format("%s type %s -> %s", label, springParam.type(), quarkusParam.type()));
            }
        }
        for (Map.Entry<String, RestParameter> entry : quarkusParams.entrySet()) {
            if (!springParams.containsKey(entry.getKey())) {
                RestParameter p = entry.getValue();
                warnings.add("extra " + p.kind().name().toLowerCase() + " param '" + p.name() + "'");
            }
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
            List<String> failures, List<String> warnings) {
        String springType = responseBodyType(spring.returnType());
        String quarkusType = responseBodyType(quarkus.returnType());
        if (springType == null && quarkusType == null) {
            return;
        }
        if (springType == null || quarkusType == null) {
            // e.g. ResponseEntity<Todo> -> Response: the entity is only known from the method body
            warnings.add(String.format("cannot compare response type %s -> %s",
                    spring.returnType(), quarkus.returnType()));
        } else if (!springType.equals(quarkusType)) {
            failures.add(String.format("response type %s -> %s", spring.returnType(), quarkus.returnType()));
        }
    }

    /**
     * Compares media types. When one side declares nothing, JSON is assumed: it is the default for
     * Spring MVC with Jackson and for Quarkus REST.
     *
     * @param relevant false skips the check (consumes on an endpoint without a request body)
     */
    private static void compareMediaTypes(String label, Set<String> spring, Set<String> quarkus, boolean relevant,
            List<String> failures, List<String> warnings) {
        if (!relevant || spring.equals(quarkus)) {
            return;
        }
        if (!spring.isEmpty() && !quarkus.isEmpty()) {
            failures.add(String.format("%s %s -> %s", label, spring, quarkus));
            return;
        }
        Set<String> declared = spring.isEmpty() ? quarkus : spring;
        if (!declared.equals(Set.of(JSON))) {
            warnings.add(String.format("%s %s -> %s (one side uses the default)", label,
                    spring.isEmpty() ? "default" : spring, quarkus.isEmpty() ? "default" : quarkus));
        }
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
     * Removes packages and spaces, and boxes primitives so that {@code long} and {@code Long} match.
     */
    static String normalizeType(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        String t = type.replaceAll("\\s+", "")
                .replaceAll("\\b(?:[a-z_][\\w]*\\.)+([A-Z])", "$1");
        return BOXED.getOrDefault(t, t);
    }
}
