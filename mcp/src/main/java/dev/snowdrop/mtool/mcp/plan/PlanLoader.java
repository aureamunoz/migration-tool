package dev.snowdrop.mtool.mcp.plan;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.MapTo;
import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.PlanQuery;
import dev.snowdrop.mtool.model.analyze.ScannerType;
import dev.snowdrop.mtool.parser.QueryUtils;
import dev.snowdrop.mtool.parser.QueryVisitor;

/**
 * Reads and validates an {@link AnalyzePlan} file: YAML ({@code .yaml}, {@code .yml}) or JSON ({@code .json}).
 * <p>
 * A plan which is not valid is rejected as a whole, with a message naming the faulty query: missing {@code id} or
 * {@code query}, {@code id} not in kebab-case, duplicated or reserved, unknown scanner, unknown field (e.g. a typo),
 * precondition which cannot be parsed. A query which cannot be parsed is not a plan error: it is reported as invalid in
 * the analyze report, as the inline queries.
 */
public final class PlanLoader {

    /** Id reserved for the result of the precondition in the analyze report. */
    public static final String PRECONDITION_ID = "precondition";

    private static final List<String> EXTENSIONS = List.of(".yaml", ".yml", ".json");

    /**
     * Folder of the plans packaged in the JAR (copied from {@code mcp/skills/analyze/plans} by the build).
     */
    public static final String BUILT_IN_DIR = "plans/";

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");

    // Path of a field of migration-spec.yaml, e.g. detected_features.spring_kafka
    private static final Pattern TO_PATTERN = Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*");

    // JSON is valid YAML: one mapper reads both formats. Unknown fields are rejected to report the typos
    private static final YAMLMapper MAPPER = YAMLMapper.builder()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true)
            .build();

    private static final Set<String> SCANNERS = Arrays.stream(ScannerType.values())
            .map(ScannerType::label)
            .collect(Collectors.toCollection(java.util.LinkedHashSet::new));

    private PlanLoader() {
    }

    /**
     * {@code true} when the value is the path of a plan file: it ends with {@code .yaml}, {@code .yml} or {@code .json}.
     */
    public static boolean isPlanFile(String value) {
        if (value == null) {
            return false;
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        return EXTENSIONS.stream().anyMatch(v::endsWith);
    }

    /**
     * Where a plan is read from.
     */
    public sealed interface Source {

        /**
         * Name of the plan file, e.g. {@code spring-quarkus-planning.yml}: the name of the plan when the plan has none.
         */
        String fileName();

        /**
         * A file which the guardrail checks against {@code quarkit.allowed-dirs}: a path given by the user, or a plan
         * of the working directory when {@code quarkit.plans-dir} is not configured.
         */
        record File(Path path) implements Source {

            @Override
            public String fileName() {
                return path.getFileName().toString();
            }
        }

        /**
         * A file of the directory {@code quarkit.plans-dir}, configured by whoever starts the server: not checked by the
         * guardrail, as {@code quarkit.allowed-dirs}.
         */
        record PlansDir(Path path) implements Source {

            @Override
            public String fileName() {
                return path.getFileName().toString();
            }
        }

        /**
         * A plan packaged in the JAR, e.g. {@code spring-quarkus-planning.yml}.
         */
        record BuiltIn(String name) implements Source {

            @Override
            public String fileName() {
                return name;
            }
        }
    }

    /**
     * Where the plan {@code value} is read from, as for {@code application.properties} in Quarkus: the plan of the JAR
     * is the default, and a file of the plans directory overrides it.
     * <ol>
     * <li>A path (it has a {@code /}): this file.</li>
     * <li>A name, e.g. {@code spring-quarkus-planning.yml}: the file of this name in the plans directory when it
     * exists, otherwise the plan of this name in the JAR. The plans directory is {@code plansDir}, or the working
     * directory when it is not configured.</li>
     * </ol>
     *
     * @param value the value of the argument {@code query}, a plan file ({@link #isPlanFile(String)})
     * @param plansDir the directory {@code quarkit.plans-dir}, when configured
     * @throws IllegalArgumentException when the value is a name, and neither the plans directory nor the JAR has this
     *         plan
     */
    public static Source locate(String value, Optional<Path> plansDir) {
        String name = value.trim();
        if (!isName(name)) {
            return new Source.File(Paths.get(name).toAbsolutePath().normalize());
        }
        Path dir = plansDir.orElse(Paths.get("")).toAbsolutePath().normalize();
        Path file = dir.resolve(name);
        if (Files.isRegularFile(file)) {
            // Only a configured plans directory is trusted: the working directory is checked by the guardrail
            return plansDir.isPresent() ? new Source.PlansDir(file) : new Source.File(file);
        }
        if (builtIn(name).isPresent()) {
            return new Source.BuiltIn(name);
        }
        throw new IllegalArgumentException("Plan not found: '" + name + "' is neither in " + dir
                + " nor a plan packaged with the server");
    }

    /**
     * Reads and validates the plan, see {@link #locate(String, Optional)}.
     */
    public static AnalyzePlan load(Source source) throws IOException {
        return switch (source) {
            case Source.File file -> load(file.path());
            case Source.PlansDir file -> load(file.path());
            case Source.BuiltIn builtIn -> loadBuiltIn(builtIn.name());
        };
    }

    private static boolean isName(String value) {
        return !value.contains("/") && !value.contains("\\");
    }

    /**
     * The built-in plan of this name: empty when the value is a path (it has a '/') or no such plan exists.
     */
    private static Optional<URL> builtIn(String name) {
        if (!isName(name)) {
            return Optional.empty();
        }
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = PlanLoader.class.getClassLoader();
        }
        return Optional.ofNullable(loader.getResource(BUILT_IN_DIR + name));
    }

    /**
     * Reads and validates the plan file.
     *
     * @throws IllegalArgumentException when the file does not exist or the plan is not valid
     * @throws IOException when the file cannot be read
     */
    public static AnalyzePlan load(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("Plan file not found: " + file);
        }
        return load(file.toString(), () -> MAPPER.readTree(file.toFile()));
    }

    /**
     * Reads and validates the plan packaged in the JAR.
     *
     * @throws IllegalArgumentException when no built-in plan has this name, or the plan is not valid
     * @throws IOException when the plan cannot be read
     */
    static AnalyzePlan loadBuiltIn(String name) throws IOException {
        URL url = builtIn(name.trim())
                .orElseThrow(() -> new IllegalArgumentException("Built-in plan not found: " + name));
        return load(name.trim() + " (packaged with the server)", () -> MAPPER.readTree(url));
    }

    private interface Reader {
        JsonNode read() throws IOException;
    }

    private static AnalyzePlan load(String where, Reader reader) throws IOException {
        JsonNode root;
        AnalyzePlan plan;
        try {
            root = reader.read();
            checkQueriesAreObjects(where, root);
            plan = MAPPER.treeToValue(root, AnalyzePlan.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid plan file " + where + ": " + e.getOriginalMessage());
        }
        validate(where, plan);
        return plan;
    }

    /**
     * The queries must be objects with an {@code id} and a {@code query}: the plain strings of the former plans (e.g.
     * {@code - find all java.class}) get a clear message instead of a Jackson error.
     */
    private static void checkQueriesAreObjects(String file, JsonNode root) {
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("Invalid plan file " + file + ": expected 'name', 'scanner', 'precondition' "
                    + "and 'queries'");
        }
        JsonNode queries = root.path("queries");
        for (int i = 0; i < queries.size(); i++) {
            JsonNode query = queries.get(i);
            if (!query.isObject()) {
                throw new IllegalArgumentException("Invalid plan file " + file + ": query #" + (i + 1) + " ("
                        + query.asText() + ") must be an object with an 'id' and a 'query', e.g. "
                        + "'- {id: java-classes, query: find all java.class}'");
            }
        }
    }

    private static void validate(String file, AnalyzePlan plan) {
        String prefix = "Invalid plan file " + file + ": ";
        checkScanner(prefix + "plan", plan.scanner());
        if (plan.precondition() != null) {
            if (plan.precondition().isBlank()) {
                throw new IllegalArgumentException(prefix + "the precondition is empty");
            }
            if (!isParsable(plan.precondition())) {
                throw new IllegalArgumentException(prefix + "the precondition cannot be parsed with the query "
                        + "language: " + plan.precondition());
            }
        }
        if (plan.queries() == null || plan.queries().isEmpty()) {
            throw new IllegalArgumentException(prefix + "the plan has no queries");
        }
        Set<String> ids = new HashSet<>();
        Map<String, String> targets = new HashMap<>();
        for (int i = 0; i < plan.queries().size(); i++) {
            PlanQuery query = plan.queries().get(i);
            String name = "query #" + (i + 1) + (query.id() == null ? "" : " '" + query.id() + "'");
            if (query.id() == null || query.id().isBlank()) {
                throw new IllegalArgumentException(prefix + name + " has no 'id'");
            }
            if (!ID_PATTERN.matcher(query.id()).matches()) {
                throw new IllegalArgumentException(prefix + name + ": the id must be in kebab-case (lowercase letters, "
                        + "digits and '-'), e.g. 'spring-dependencies'");
            }
            if (PRECONDITION_ID.equals(query.id())) {
                throw new IllegalArgumentException(prefix + name + ": the id '" + PRECONDITION_ID
                        + "' is reserved for the precondition");
            }
            if (!ids.add(query.id())) {
                throw new IllegalArgumentException(prefix + name + ": the id is already used by another query");
            }
            if (query.query() == null || query.query().isBlank()) {
                throw new IllegalArgumentException(prefix + name + " has no 'query'");
            }
            checkScanner(prefix + name, query.scanner());
            checkMapTo(prefix + name, query, targets);
        }
    }

    /**
     * Checks the {@code mapTo} entries of a query: a known {@code from}, a {@code to} which is a path of
     * migration-spec.yaml, and a {@code to} which no other query writes (one value would replace the other).
     *
     * @param targets the {@code to} already written by the previous queries, with the id of their query
     */
    private static void checkMapTo(String where, PlanQuery query, Map<String, String> targets) {
        for (int i = 0; i < query.mapTo().size(); i++) {
            MapTo mapTo = query.mapTo().get(i);
            String entry = "mapTo #" + (i + 1);
            if (mapTo.from() == null || mapTo.from().isBlank()) {
                throw new IllegalArgumentException(where + ": " + entry + " has no 'from'");
            }
            if (mapTo.to() == null || mapTo.to().isBlank()) {
                throw new IllegalArgumentException(where + ": " + entry + " has no 'to'");
            }
            if (!OutputMapper.isValidFrom(mapTo.from())) {
                throw new IllegalArgumentException(where + ": " + entry + ": unknown 'from' '" + mapTo.from()
                        + "', use exists, count, complexity or the path of a field of the match, e.g. result.version");
            }
            if (!TO_PATTERN.matcher(mapTo.to()).matches()) {
                throw new IllegalArgumentException(where + ": " + entry + ": the 'to' '" + mapTo.to() + "' must be a "
                        + "path of migration-spec.yaml in snake_case, e.g. detected_features.spring_kafka");
            }
            String previous = targets.putIfAbsent(mapTo.to(), query.id());
            if (previous != null) {
                throw new IllegalArgumentException(where + ": " + entry + ": '" + mapTo.to()
                        + "' is already written by the query '" + previous + "'");
            }
        }
    }

    private static void checkScanner(String where, String scanner) {
        if (scanner != null && !SCANNERS.contains(scanner)) {
            throw new IllegalArgumentException(where + ": unknown scanner '" + scanner + "', use one of " + SCANNERS);
        }
    }

    /**
     * {@code true} when the whole query is parsed without syntax error: a part of the query must not be ignored, e.g.
     * the text after a lowercase {@code and}.
     */
    private static boolean isParsable(String query) {
        try {
            QueryVisitor visitor = QueryUtils.parseStrict(query.trim()).visitor();
            return !visitor.getSimpleQueries().isEmpty() || !visitor.getOrQueries().isEmpty()
                    || !visitor.getAndQueries().isEmpty();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
