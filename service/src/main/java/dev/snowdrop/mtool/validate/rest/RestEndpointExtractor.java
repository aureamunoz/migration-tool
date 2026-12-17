package dev.snowdrop.mtool.validate.rest;

import dev.snowdrop.mtool.model.analyze.AnnotationInfo;
import dev.snowdrop.mtool.model.java.JavaMethod;
import dev.snowdrop.mtool.model.java.JavaParameter;
import dev.snowdrop.mtool.model.java.JavaTypeDeclaration;
import dev.snowdrop.mtool.model.java.JavaTypeKind;
import dev.snowdrop.mtool.model.validate.rest.RestEndpoint;
import dev.snowdrop.mtool.model.validate.rest.RestParameter;
import dev.snowdrop.mtool.model.validate.rest.RestParameter.Kind;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds a {@link RestEndpoint} for each HTTP operation found in a Java project.
 *
 * <p>
 * Works on {@link JavaTypeDeclaration}, so it runs with every {@code JavaAnalyzer}.
 * It reads two programming models:
 * </p>
 * <ul>
 * <li>Spring MVC: {@code @RestController} / {@code @Controller} classes,
 * {@code @RequestMapping} and the {@code @GetMapping} family,
 * {@code @PathVariable}, {@code @RequestParam}, {@code @RequestHeader}, {@code @CookieValue},
 * {@code @RequestBody}.</li>
 * <li>Jakarta REST (RESTEasy and Quarkus REST): {@code @Path} classes, {@code @GET} and the other
 * verbs, {@code @Produces}/{@code @Consumes}, {@code @PathParam}, {@code @QueryParam},
 * {@code @FormParam}, {@code @HeaderParam}, {@code @CookieParam}, and the Quarkus REST
 * {@code @RestPath}/{@code @RestQuery}/... variants.</li>
 * </ul>
 *
 * <p>
 * Limits (all need cross-file or semantic analysis):
 * </p>
 * <ul>
 * <li>Mappings inherited from an interface or a superclass are not seen, and interfaces are skipped.</li>
 * <li>Paths and media types that use constants are kept as raw text and flagged as unresolved.</li>
 * <li>Parameters bound to an object (Spring model attribute or {@code Pageable}, Jakarta REST
 * {@code @BeanParam}) are not listed: the endpoint is flagged with {@code openParameters}.</li>
 * </ul>
 */
public class RestEndpointExtractor {

    private static final Map<String, String> SPRING_VERB_ANNOTATIONS = Map.of(
            "GetMapping", "GET",
            "PostMapping", "POST",
            "PutMapping", "PUT",
            "DeleteMapping", "DELETE",
            "PatchMapping", "PATCH");

    private static final Set<String> JAXRS_VERBS = Set.of(
            "GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS");

    private static final Map<String, Kind> JAXRS_PARAM_ANNOTATIONS = Map.ofEntries(
            Map.entry("PathParam", Kind.PATH),
            Map.entry("RestPath", Kind.PATH),
            Map.entry("QueryParam", Kind.QUERY),
            Map.entry("RestQuery", Kind.QUERY),
            Map.entry("FormParam", Kind.QUERY),
            Map.entry("RestForm", Kind.QUERY),
            Map.entry("HeaderParam", Kind.HEADER),
            Map.entry("RestHeader", Kind.HEADER),
            Map.entry("CookieParam", Kind.COOKIE),
            Map.entry("RestCookie", Kind.COOKIE));

    /** Jakarta REST parameter annotations that do not bind a request value we compare. */
    private static final Set<String> JAXRS_IGNORED_PARAM_ANNOTATIONS = Set.of(
            "Context", "BeanParam", "Suspended", "MatrixParam", "RestMatrix");

    /** Types that Jakarta REST / Quarkus REST inject without any annotation. */
    private static final Set<String> JAXRS_CONTEXT_TYPES = Set.of(
            "UriInfo", "HttpHeaders", "SecurityContext", "Request", "AsyncResponse",
            "ContainerRequestContext", "ResourceInfo", "SimpleResourceInfo", "Providers",
            "Sse", "SseEventSink", "HttpServerRequest", "HttpServerResponse", "RoutingContext",
            "ServerRequestContext");

    private static final Map<String, Kind> SPRING_PARAM_ANNOTATIONS = Map.of(
            "PathVariable", Kind.PATH,
            "RequestParam", Kind.QUERY,
            "RequestHeader", Kind.HEADER,
            "CookieValue", Kind.COOKIE);

    /** Arguments that Spring MVC resolves from the request context, not from request parameters. */
    private static final Set<String> SPRING_CONTEXT_TYPES = Set.of(
            "BindingResult", "Errors", "Model", "ModelMap", "RedirectAttributes", "SessionStatus",
            "HttpServletRequest", "HttpServletResponse", "ServletRequest", "ServletResponse", "HttpSession",
            "WebRequest", "NativeWebRequest", "ServerWebExchange", "ServerHttpRequest", "ServerHttpResponse",
            "Principal", "Authentication", "Locale", "TimeZone", "ZoneId", "UriComponentsBuilder",
            "HttpEntity", "HttpMethod", "InputStream", "OutputStream", "Reader", "Writer");

    /** Return types of a Spring MVC handler that name or describe a view. */
    private static final Set<String> SPRING_VIEW_TYPES = Set.of("String", "ModelAndView", "View");

    /** Return types of a Quarkus REST method that render a Qute template. */
    private static final Set<String> QUTE_VIEW_TYPES = Set.of("TemplateInstance", "Uni<TemplateInstance>");

    private static final Pattern TEMPLATE_VARIABLE = Pattern.compile("\\{\\s*(\\w+)\\s*(?::[^}]*)?}");

    /** Types that Spring binds as a request parameter when the argument has no annotation. */
    private static final Set<String> SIMPLE_TYPES = Set.of(
            "String", "Long", "long", "Integer", "int", "Short", "short", "Byte", "byte",
            "Boolean", "boolean", "Double", "double", "Float", "float", "Character", "char",
            "BigDecimal", "BigInteger", "UUID", "LocalDate", "LocalDateTime", "LocalTime",
            "Instant", "OffsetDateTime", "ZonedDateTime", "Date");

    private static final Map<String, String> MEDIA_TYPE_CONSTANTS = Map.ofEntries(
            Map.entry("APPLICATION_JSON", "application/json"),
            Map.entry("APPLICATION_XML", "application/xml"),
            Map.entry("APPLICATION_FORM_URLENCODED", "application/x-www-form-urlencoded"),
            Map.entry("APPLICATION_OCTET_STREAM", "application/octet-stream"),
            Map.entry("APPLICATION_PROBLEM_JSON", "application/problem+json"),
            Map.entry("APPLICATION_NDJSON", "application/x-ndjson"),
            Map.entry("APPLICATION_PDF", "application/pdf"),
            Map.entry("MULTIPART_FORM_DATA", "multipart/form-data"),
            Map.entry("TEXT_PLAIN", "text/plain"),
            Map.entry("TEXT_HTML", "text/html"),
            Map.entry("TEXT_XML", "text/xml"),
            Map.entry("TEXT_EVENT_STREAM", "text/event-stream"),
            Map.entry("SERVER_SENT_EVENTS", "text/event-stream"),
            Map.entry("WILDCARD", "*/*"),
            Map.entry("ALL", "*/*"));

    public List<RestEndpoint> extractEndpoints(List<JavaTypeDeclaration> types) {
        List<RestEndpoint> endpoints = new ArrayList<>();
        if (types == null) {
            return endpoints;
        }
        for (JavaTypeDeclaration type : types) {
            if (isSpringController(type)) {
                extractSpring(type, endpoints);
            } else if (isJaxRsResource(type)) {
                extractJaxRs(type, endpoints);
            }
        }
        return endpoints;
    }

    /** Number of classes that declare at least one endpoint. */
    public static long countResources(List<RestEndpoint> endpoints) {
        return endpoints.stream().map(RestEndpoint::className).distinct().count();
    }

    // --- Spring MVC ---

    private static boolean isSpringController(JavaTypeDeclaration type) {
        return findAnnotation(type.annotations(), "RestController").isPresent()
                || findAnnotation(type.annotations(), "Controller").isPresent();
    }

    private void extractSpring(JavaTypeDeclaration type, List<RestEndpoint> endpoints) {
        // in a @Controller, a handler that returns a view name renders a page, unless @ResponseBody is set
        boolean viewController = findAnnotation(type.annotations(), "RestController").isEmpty()
                && findAnnotation(type.annotations(), "ResponseBody").isEmpty();
        Optional<AnnotationInfo> classMapping = findAnnotation(type.annotations(), "RequestMapping");
        List<Value> classPaths = classMapping.map(a -> pathValues(a, "value", "path")).orElse(List.of());
        Set<String> classProduces = classMapping.map(a -> mediaTypes(a.getArgument("produces"))).orElse(Set.of());
        Set<String> classConsumes = classMapping.map(a -> mediaTypes(a.getArgument("consumes"))).orElse(Set.of());

        for (JavaMethod method : type.methods()) {
            for (AnnotationInfo ann : method.annotations()) {
                String name = simpleName(ann.name());
                List<String> verbs;
                if (SPRING_VERB_ANNOTATIONS.containsKey(name)) {
                    verbs = List.of(SPRING_VERB_ANNOTATIONS.get(name));
                } else if ("RequestMapping".equals(name)) {
                    verbs = requestMethods(ann.getArgument("method"));
                } else {
                    continue;
                }

                Set<String> produces = mediaTypes(ann.getArgument("produces"));
                Set<String> consumes = mediaTypes(ann.getArgument("consumes"));
                ParsedParameters params = springParameters(method);
                boolean view = viewController
                        && findAnnotation(method.annotations(), "ResponseBody").isEmpty()
                        && SPRING_VIEW_TYPES.contains(simpleName(method.returnType()));

                for (Value classPath : orRoot(classPaths)) {
                    for (Value methodPath : orRoot(pathValues(ann, "value", "path"))) {
                        String path = joinPaths(classPath, methodPath);
                        for (String verb : verbs) {
                            endpoints.add(new RestEndpoint(
                                    type.simpleName(), method.name(), verb, path,
                                    classPath.literal() && methodPath.literal(),
                                    withTemplateVariables(path, params.parameters()), params.open(),
                                    params.bodyType(), method.returnType(), view,
                                    consumes.isEmpty() ? classConsumes : consumes,
                                    produces.isEmpty() ? classProduces : produces));
                        }
                    }
                }
            }
        }
    }

    private static List<String> requestMethods(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of(RestEndpoint.ANY_METHOD);
        }
        List<String> verbs = new ArrayList<>();
        for (String element : splitArray(raw)) {
            verbs.add(simpleName(element.trim()));
        }
        return verbs;
    }

    private static ParsedParameters springParameters(JavaMethod method) {
        List<RestParameter> parameters = new ArrayList<>();
        String bodyType = null;
        boolean open = false;

        for (JavaParameter param : method.parameters()) {
            List<AnnotationInfo> annotations = param.annotations();
            if (findAnnotation(annotations, "RequestBody").isPresent()) {
                bodyType = param.typeName();
                continue;
            }
            boolean bound = false;
            for (AnnotationInfo ann : annotations) {
                Kind kind = SPRING_PARAM_ANNOTATIONS.get(simpleName(ann.name()));
                if (kind != null) {
                    String name = firstNonNull(ann.getArgument("value"), ann.getArgument("name"));
                    // @RequestParam Map<String, String> binds every parameter: nothing to compare by name
                    if (name != null || !param.typeName().startsWith("Map")) {
                        parameters.add(new RestParameter(kind, unquoteOr(name, param.name()), param.typeName()));
                    }
                    bound = true;
                    break;
                }
            }
            if (bound) {
                continue;
            }
            if (findAnnotation(annotations, "ModelAttribute").isPresent()) {
                open = true;
            } else if (SIMPLE_TYPES.contains(param.typeName())) {
                // Spring binds an unannotated simple-type argument as @RequestParam
                parameters.add(new RestParameter(Kind.QUERY, param.name(), param.typeName()));
            } else if (!SPRING_CONTEXT_TYPES.contains(simpleName(rawType(param.typeName())))) {
                // any other unannotated object is a model attribute, filled from request parameters
                // (a form, or a Pageable): we cannot list them
                open = true;
            }
        }
        return new ParsedParameters(List.copyOf(parameters), bodyType, open);
    }

    // --- Jakarta REST ---

    private static boolean isJaxRsResource(JavaTypeDeclaration type) {
        // Interfaces are REST clients (@RegisterRestClient) or contracts implemented by a resource class:
        // reading the implementation needs cross-file analysis.
        if (type.kind() == JavaTypeKind.INTERFACE) {
            return false;
        }
        if (findAnnotation(type.annotations(), "Path").isPresent()) {
            return true;
        }
        return type.methods().stream().anyMatch(m -> jaxRsVerb(m) != null);
    }

    private void extractJaxRs(JavaTypeDeclaration type, List<RestEndpoint> endpoints) {
        Value classPath = findAnnotation(type.annotations(), "Path")
                .map(a -> firstOrRoot(pathValues(a, "value")))
                .orElse(Value.ROOT);
        Set<String> classProduces = findAnnotation(type.annotations(), "Produces")
                .map(a -> mediaTypes(a.getArgument("value"))).orElse(Set.of());
        Set<String> classConsumes = findAnnotation(type.annotations(), "Consumes")
                .map(a -> mediaTypes(a.getArgument("value"))).orElse(Set.of());

        for (JavaMethod method : type.methods()) {
            String verb = jaxRsVerb(method);
            if (verb == null) {
                // no verb: either a plain method or a sub-resource locator
                continue;
            }
            Value methodPath = findAnnotation(method.annotations(), "Path")
                    .map(a -> firstOrRoot(pathValues(a, "value")))
                    .orElse(Value.ROOT);
            Set<String> produces = findAnnotation(method.annotations(), "Produces")
                    .map(a -> mediaTypes(a.getArgument("value"))).orElse(classProduces);
            Set<String> consumes = findAnnotation(method.annotations(), "Consumes")
                    .map(a -> mediaTypes(a.getArgument("value"))).orElse(classConsumes);
            ParsedParameters params = jaxRsParameters(method);
            String path = joinPaths(classPath, methodPath);
            boolean view = QUTE_VIEW_TYPES.contains(simpleTypeName(method.returnType()));

            endpoints.add(new RestEndpoint(
                    type.simpleName(), method.name(), verb, path,
                    classPath.literal() && methodPath.literal(),
                    withTemplateVariables(path, params.parameters()), params.open(),
                    params.bodyType(), method.returnType(), view,
                    consumes, produces));
        }
    }

    private static String jaxRsVerb(JavaMethod method) {
        for (AnnotationInfo ann : method.annotations()) {
            String name = simpleName(ann.name());
            if (JAXRS_VERBS.contains(name)) {
                return name;
            }
        }
        return null;
    }

    private static ParsedParameters jaxRsParameters(JavaMethod method) {
        List<RestParameter> parameters = new ArrayList<>();
        String bodyType = null;
        boolean open = false;

        for (JavaParameter param : method.parameters()) {
            boolean handled = false;
            for (AnnotationInfo ann : param.annotations()) {
                String annName = simpleName(ann.name());
                Kind kind = JAXRS_PARAM_ANNOTATIONS.get(annName);
                if (kind != null) {
                    // Quarkus REST @RestPath, @RestQuery... default to the Java parameter name
                    parameters.add(new RestParameter(kind,
                            unquoteOr(ann.getArgument("value"), param.name()), param.typeName()));
                    handled = true;
                    break;
                }
                if (JAXRS_IGNORED_PARAM_ANNOTATIONS.contains(annName)) {
                    // a @BeanParam class holds @QueryParam / @FormParam fields we do not read
                    open |= "BeanParam".equals(annName);
                    handled = true;
                    break;
                }
            }
            if (!handled && !JAXRS_CONTEXT_TYPES.contains(simpleName(param.typeName()))) {
                bodyType = param.typeName();
            }
        }
        return new ParsedParameters(List.copyOf(parameters), bodyType, open);
    }

    /**
     * Adds a path parameter for each template variable the method does not declare. Spring code often
     * reads it in a {@code @ModelAttribute} method instead of the handler, but it is still part of the URL.
     */
    static List<RestParameter> withTemplateVariables(String path, List<RestParameter> parameters) {
        List<RestParameter> result = new ArrayList<>(parameters);
        Matcher m = TEMPLATE_VARIABLE.matcher(path);
        while (m.find()) {
            String name = m.group(1);
            boolean declared = parameters.stream()
                    .anyMatch(p -> p.kind() == Kind.PATH && p.name().equals(name));
            if (!declared) {
                result.add(new RestParameter(Kind.PATH, name, null));
            }
        }
        return List.copyOf(result);
    }

    // --- Annotation values ---

    /** A path fragment: a string literal, or raw source text when it is a constant or an expression. */
    private record Value(String text, boolean literal) {
        static final Value ROOT = new Value("", true);
    }

    private record ParsedParameters(List<RestParameter> parameters, String bodyType, boolean open) {
    }

    private static List<Value> pathValues(AnnotationInfo ann, String... keys) {
        for (String key : keys) {
            String raw = ann.getArgument(key);
            if (raw != null) {
                return splitArray(raw).stream().map(RestEndpointExtractor::toValue).toList();
            }
        }
        return List.of();
    }

    private static Value toValue(String expression) {
        String expr = expression.trim();
        // "a" + "b" is fine as long as every part is a literal
        List<String> parts = splitOutsideQuotes(expr, '+');
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            String p = part.trim();
            if (!isStringLiteral(p)) {
                return new Value(expr, false);
            }
            sb.append(p, 1, p.length() - 1);
        }
        return new Value(sb.toString(), true);
    }

    private static List<Value> orRoot(List<Value> values) {
        return values.isEmpty() ? List.of(Value.ROOT) : values;
    }

    private static Value firstOrRoot(List<Value> values) {
        return values.isEmpty() ? Value.ROOT : values.get(0);
    }

    static String joinPaths(Value base, Value sub) {
        if (!base.literal() || !sub.literal()) {
            return (base.text() + " + " + sub.text()).replaceAll("^ \\+ | \\+ $", "");
        }
        return normalizePath(base.text() + "/" + sub.text());
    }

    /**
     * Adds a leading slash, removes duplicate and trailing slashes,
     * and drops regular expressions from path variables ({@code {id:\d+}} becomes {@code {id}}).
     */
    public static String normalizePath(String path) {
        String p = path.replaceAll("\\{\\s*(\\w+)\\s*:[^}]*}", "{$1}");
        p = ("/" + p).replaceAll("/+", "/");
        if (p.length() > 1 && p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    static Set<String> mediaTypes(String raw) {
        Set<String> result = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        for (String element : splitArray(raw)) {
            String e = element.trim();
            if (isStringLiteral(e)) {
                // "application/json, text/plain" is also valid in a single string
                for (String part : e.substring(1, e.length() - 1).split(",")) {
                    if (!part.isBlank()) {
                        result.add(normalizeMediaType(part));
                    }
                }
            } else {
                result.add(normalizeMediaType(e));
            }
        }
        return result;
    }

    /** Maps Spring and Jakarta REST {@code MediaType} constants to the MIME type they stand for. */
    static String normalizeMediaType(String mediaType) {
        String m = mediaType.trim();
        String constant = simpleName(m).replaceAll("_VALUE$", "").replaceAll("_TYPE$", "");
        String mapped = MEDIA_TYPE_CONSTANTS.get(constant);
        if (mapped != null) {
            return mapped;
        }
        // drop parameters such as ;charset=UTF-8
        int semicolon = m.indexOf(';');
        if (semicolon > 0) {
            m = m.substring(0, semicolon);
        }
        return m.toLowerCase().trim();
    }

    private static List<String> splitArray(String raw) {
        String r = raw.trim();
        if (r.startsWith("{") && r.endsWith("}")) {
            r = r.substring(1, r.length() - 1);
        }
        return splitOutsideQuotes(r, ',').stream()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static List<String> splitOutsideQuotes(String text, char separator) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' && (i == 0 || text.charAt(i - 1) != '\\')) {
                inQuotes = !inQuotes;
            }
            if (c == separator && !inQuotes) {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        parts.add(current.toString());
        return parts;
    }

    private static boolean isStringLiteral(String s) {
        return s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"");
    }

    private static String unquoteOr(String raw, String fallback) {
        if (raw == null) {
            return fallback;
        }
        String r = raw.trim();
        return isStringLiteral(r) ? r.substring(1, r.length() - 1) : r;
    }

    private static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    private static Optional<AnnotationInfo> findAnnotation(List<AnnotationInfo> annotations, String simpleName) {
        return annotations.stream()
                .filter(a -> simpleName.equals(simpleName(a.name())))
                .findFirst();
    }

    /** {@code Map<String, String>} becomes {@code Map}. */
    private static String rawType(String type) {
        int generic = type.indexOf('<');
        return generic >= 0 ? type.substring(0, generic) : type;
    }

    /**
     * Simple names inside a generic type: {@code Uni<io.quarkus.qute.TemplateInstance>} becomes {@code Uni<TemplateInstance>}.
     */
    private static String simpleTypeName(String type) {
        if (type == null) {
            return "";
        }
        return type.replaceAll("\\s+", "").replaceAll("\\b(?:[a-z_]\\w*\\.)+([A-Z])", "$1");
    }

    static String simpleName(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1) : name;
    }
}
