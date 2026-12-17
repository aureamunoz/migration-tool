package dev.snowdrop.mtool.scanner.openrewrite;

import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.match.AnnotationMatch;
import dev.snowdrop.mtool.scanner.utils.JavaNames;
import dev.snowdrop.mtool.model.analyze.match.FileContentMatch;
import dev.snowdrop.mtool.model.analyze.match.JavaTypeMatch;
import dev.snowdrop.mtool.model.analyze.match.Match;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.analyze.match.RecipeMatch;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.ScannerType;
import dev.snowdrop.mtool.model.openrewrite.RecipeDefinition;
import dev.snowdrop.mtool.model.openrewrite.RecipeHolder;
import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.scanner.QueryScanner;
import dev.snowdrop.rewrite.service.RewriteService;
import dev.snowdrop.rewrite.ResultsContainer;
import dev.snowdrop.rewrite.config.RewriteConfig;
import org.jboss.logging.Logger;
import org.openrewrite.DataTable;
import org.openrewrite.RecipeRun;
import org.openrewrite.java.table.ClassHierarchy;
import org.openrewrite.table.SearchResults;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Scanner implementation for Java-related queries using OpenRewrite.
 * Handles queries like java.annotation, java.referenced, java.method, etc.
 */
public class OpenRewriteQueryScanner implements QueryScanner {

    private static final Logger logger = Logger.getLogger(OpenRewriteQueryScanner.class);
    public static final String MAVEN_OPENREWRITE_PLUGIN_GROUP = "org.openrewrite.maven";
    public static final String MAVEN_OPENREWRITE_PLUGIN_ARTIFACT = "rewrite-maven-plugin";
    private static final String KEY_VALUE_DELIMITER = "=";

    private static RewriteService rewriteServiceInstance;

    @Deprecated
    @Override
    public List<Result> executeQueries(Config config, Set<Query> queries) {
        logger.infof("OpenRewrite scanner executing %d queries", queries.size());

        List<Result> allResults = new ArrayList<>();

        for (Query q : queries) {
            List<Result> partial = scansCodeFor(config, q);

            if (partial != null && !partial.isEmpty()) {
                allResults.addAll(partial);
            }
        }

        logger.infof("OpenRewrite scanner completed. Total matches found: %d", allResults.size());
        return allResults;
    }

    @Override
    public List<Result> scansCodeFor(Config config, Query query) {
        return scansCode(config, query);
    }

    /****
     * New method using the RewriteClient.
     *
     * @param config
     * @return
     */
    private List<Result> scansCode(Config config, Query q) {
        logger.infof("OpenRewrite scanner executing 1 query");

        if (config.scanner() != null && !ScannerType.OPENREWRITE.label().equals(config.scanner())) {
            return new ArrayList<>();
        }

        /*
         * Create from the query its corresponding Openrewrite Recipe
         * The RecipeHolder handles the definition of the Recipe like the list of the Java Recipe class
         * to be executed.
         *
         * Remark: This is similar to a YAML Recipes file
         *
         * type: specs.openrewrite.org/v1beta/recipe
         * name: dev.snowdrop.mtool.openrewrite.ConditionToMatch
         * displayName: Search a Java annotation
         * description: Search a Java annotation.
         * recipeList:
         * - org.openrewrite.java.search.FindAnnotations:
         * annotationPattern:
         * matchMetaAnnotations: false
         *
         */
        RecipeHolder recipeHolder = parse(q);

        List<Result> matches;
        try {
            matches = applyRecipes(config, recipeHolder, q.fileType() + "-" + q.symbol());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        if (matches.isEmpty()) {
            logger.warnf("No results found");
            return new ArrayList<>();
        }
        return matches;

    }

    List<Result> findMatchsFromResults(ResultsContainer resultsContainer, RecipeDefinition recipeDefinition, String id) {
        List<Result> results = new ArrayList<>();
        List<String> findTerms = List.of("FindClass", "FindMethod");

        boolean isFindEntityRecipe = findTerms.stream().anyMatch(recipeDefinition.getFqName()::contains);
        if (!isFindEntityRecipe && !resultsContainer.isNotEmpty()) {
            logger.warnf("No match found for the recipe: %s%n", recipeDefinition.getFqName());
            return results;
        }

        RecipeRun run = resultsContainer.getRecipeRuns().get(recipeDefinition.getFqName());

        String fqName = recipeDefinition.getFqName();
        if ("org.openrewrite.java.search.FindClassHierarchy".equals(fqName)) {
            results = extractClassHierarchyResults(run, fqName, id);
        } else {
            results = extractSearchResults(run, fqName, id, recipeDefinition.getFieldMappings());
        }
        return results;
    }

    private List<Result> extractClassHierarchyResults(RecipeRun run, String fqName, String id) {
        List<Result> results = new ArrayList<>();
        Optional<Map.Entry<DataTable<?>, List<?>>> resultMap = run.getDataTables().entrySet().stream()
                .filter(entry -> entry.getKey().getName().contains("ClassHierarchy")).findFirst();

        if (resultMap.isPresent()) {
            List<ClassHierarchy.Row> rows = (List<ClassHierarchy.Row>) resultMap.get().getValue();
            for (ClassHierarchy.Row row : rows) {
                // The kind of the type and the position are not given by the data table
                JavaTypeMatch match = new JavaTypeMatch(row.getClassName(), null, blankToNull(row.getSuperclass()),
                        interfaces(row.getInterfaces()), Location.of(row.getSourcePath()));
                logger.debugf("ClassHierarchy datatable result: %s%n", match);
                results.add(new Result(id, getScannerType(), match));
            }
        } else {
            logger.warnf("No ClassHierarchy DataTable found for: %s%n", fqName);
        }
        return results;
    }

    private List<Result> extractSearchResults(RecipeRun run, String fqName, String id,
            Map<String, String> fieldMappings) {
        List<Result> results = new ArrayList<>();
        Optional<Map.Entry<DataTable<?>, List<?>>> resultMap = run.getDataTables().entrySet().stream()
                .filter(entry -> entry.getKey().getName().contains("SearchResults")).findFirst();

        if (resultMap.isPresent()) {
            List<SearchResults.Row> rows = (List<SearchResults.Row>) resultMap.get().getValue();
            for (SearchResults.Row row : rows) {
                // No position in the data table: the file and the text found
                Match match = switch (fqName) {
                    case "org.openrewrite.java.search.FindAnnotations" ->
                        annotation(row.getResult(), Location.of(row.getSourcePath()),
                                fieldMappings == null ? null : fieldMappings.get("annotationPattern"));
                    case "org.openrewrite.properties.search.FindProperties" ->
                        property(row.getResult(), row.getSourcePath());
                    default -> new RecipeMatch(row.getRecipe(), blankToNull(row.getDescription()),
                            new Location(row.getSourcePath(), null, null, row.getResult(), null));
                };
                logger.debugf("Match's recipe: %s datatable result: %s%n", row.getRecipe(), match);
                results.add(new Result(id, getScannerType(), match));
            }
        } else {
            logger.warnf("No SearchResults DataTable found for: %s%n", fqName);
        }
        return results;
    }

    /**
     * The annotation printed by OpenRewrite, e.g. {@code @Table(name = "tasks")}: its simple name (as the treesitter
     * scanner), its arguments (the single value of {@code @Path("/api")} is the argument "value"), the printed
     * annotation as text of the location.
     * <p>
     * The data table has no type: the FQN is the one written in the annotation, or the FQN of the pattern of the
     * recipe ({@code FindAnnotations} matches on the type, without meta-annotations), otherwise null.
     *
     * @param pattern the {@code annotationPattern} of the recipe, e.g. {@code @jakarta.persistence.Entity} or
     *        {@code Entity}
     */
    static AnnotationMatch annotation(String printed, Location file, String pattern) {
        String text = printed.trim();
        int open = text.indexOf('(');
        String name = (open < 0 ? text : text.substring(0, open)).replaceFirst("^@", "").trim();
        name = name.substring(name.lastIndexOf('.') + 1);
        Map<String, String> arguments = new LinkedHashMap<>();
        if (open >= 0 && text.endsWith(")")) {
            for (String argument : splitTopLevel(text.substring(open + 1, text.length() - 1))) {
                int equals = topLevelEquals(argument);
                if (equals > 0 && argument.substring(0, equals).trim().matches("\\w+")) {
                    arguments.put(argument.substring(0, equals).trim(), argument.substring(equals + 1).trim());
                } else if (!argument.isBlank()) {
                    arguments.put("value", argument.trim());
                }
            }
        }
        String fqn = JavaNames.qualifyAnnotation(open < 0 ? text : text.substring(0, open), List.of());
        if (fqn == null) {
            fqn = patternFqn(pattern);
        }
        return new AnnotationMatch(name, fqn, arguments, new Location(file.file(), null, null, text, null));
    }

    /**
     * The FQN of an annotation pattern without wildcard, e.g. {@code @jakarta.persistence.Entity(name = "x")}, or
     * null, e.g. {@code Entity} or {@code @jakarta.persistence.*}.
     */
    static String patternFqn(String pattern) {
        if (pattern == null) {
            return null;
        }
        String type = pattern.trim().replaceFirst("^@", "");
        int open = type.indexOf('(');
        type = (open < 0 ? type : type.substring(0, open)).trim();
        return type.matches("[a-z_$][\\w$]*(\\.[\\w$]+)+") ? type : null;
    }

    /**
     * The property printed by OpenRewrite, e.g. {@code spring.datasource.url=jdbc:h2:mem:}: the key as text (as the
     * file-search scanner), the property as line.
     */
    static FileContentMatch property(String printed, String file) {
        String line = printed.trim();
        int separator = -1;
        for (int i = 0; i < line.length(); i++) {
            if (line.charAt(i) == '=' || line.charAt(i) == ':') {
                separator = i;
                break;
            }
        }
        String key = separator < 0 ? line : line.substring(0, separator).trim();
        return new FileContentMatch(new Location(file, null, null, key, line));
    }

    /**
     * Splits on the commas which are not in a string, a character or brackets.
     */
    private static List<String> splitTopLevel(String s) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        Character quote = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != null) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = null;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '(' || c == '{' || c == '[') {
                depth++;
            } else if (c == ')' || c == '}' || c == ']') {
                depth--;
            } else if (c == ',' && depth == 0) {
                parts.add(s.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(s.substring(start));
        return parts;
    }

    /**
     * The index of the first '=' which is not in a string, -1 when none.
     */
    private static int topLevelEquals(String s) {
        Character quote = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != null) {
                if (c == quote) {
                    quote = null;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '=') {
                return i;
            }
        }
        return -1;
    }

    /**
     * The interfaces of a row of the ClassHierarchy data table: a comma-separated list.
     */
    static List<String> interfaces(String interfaces) {
        if (interfaces == null || interfaces.isBlank()) {
            return List.of();
        }
        return Arrays.stream(interfaces.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private List<Result> applyRecipes(Config config, RecipeHolder recipeHolder, String id) throws Exception {
        RewriteConfig cfg = new RewriteConfig();
        cfg.setAppPath(Paths.get(config.appPath()));

        // Configure the RewriteConfig using the RecipeHolder
        // The fqName corresponds to the fully qualify name of the Java Recipe class to be executed
        RecipeDefinition rd = recipeHolder.getRecipesList().getFirst();
        cfg.setFqNameRecipe(rd.getFqName());

        // Set the parameters needed to configure the fields of the Java Recipe Class
        cfg.setRecipeOptions(convertMapParametersToKeyValueSet(rd.getFieldMappings()));

        logger.debugf("Running recipe: %s with options: %s%n", cfg.getFqNameRecipe(), cfg.getRecipeOptions());

        /*
         * Previous code which has been replaced with the RewriteService singleton
         *
         * This code works as for each recipe we parse the code, create the sourceSet and reset the DataTables, etc every time
         * RewriteService svc = new RewriteService(cfg);
         * svc.init();
         */

        // Create a singleton instance of the RewriteService to allow to load only one time all the resources of a project to scan
        RewriteService svc = createRewriteServiceInstance(cfg);
        /*
         * If the SourceSet (= Tree of openrewrite J* classes) has been created, then that means that the RewriteService
         * has been also initialized, that a Context and Environment exist too.
         * It is only need in this case to update the config as we are processing a new recipe
         * and to create a new Context to reset the Map of the DataTables otherwise the Context will continue to aggregate them
         * See: https://github.com/snowdrop/quarkit/issues/212
         */
        if (svc.isSourceSetInitialized()) {
            svc.createExecutionContext();
            svc.updateConfig(cfg);
        } else {
            svc.init();
        }

        ResultsContainer run = svc.runScanner();
        return findMatchsFromResults(run, rd, id);
    }

    public static RewriteService createRewriteServiceInstance(RewriteConfig cfg) {
        if (rewriteServiceInstance == null) {
            logger.debug("Set a new instance of the RewriteService.");
            rewriteServiceInstance = new RewriteService(cfg);
        }
        logger.debug("Reuse an instance of the RewriteService.");
        return rewriteServiceInstance;
    }

    /**
     * Converts a Map of field parameter and value into a Set of "k=v" strings.
     */
    public Set<String> convertMapParametersToKeyValueSet(Map<String, String> fieldsByName) {
        if (fieldsByName == null || fieldsByName.isEmpty()) {
            return Set.of();
        }

        return fieldsByName.entrySet().stream().map(entry -> entry.getKey() + KEY_VALUE_DELIMITER + entry.getValue())
                .collect(Collectors.toSet());
    }

    public Map<String, String> convertKeyValueToFieldParameters(Set<String> rawEntries) {
        return rawEntries.stream()
                // Filter out any strings that don't contain '=' to avoid errors
                .filter(s -> s != null && s.contains("="))
                .collect(Collectors.toMap(s -> s.substring(0, s.indexOf("=")).trim(), // Key
                        s -> s.substring(s.indexOf("=") + 1).trim(), // Value
                        // Merge function: in case of duplicate keys, keep the existing one
                        (existing, replacement) -> existing));
    }

    private RecipeHolder parse(Query query) {
        //TODO: To be improved
        String key = query.fileType() + "." + query.symbol();
        if ("java.class".equals(key) && query.operation().contains("find all")) {
            return buildFindAllJavaClassRecipe(query);
        }
        return switch (key) {
            case "java.annotation" -> buildSearchAnnotationRecipe(query);
            case "source.file" -> buildFindSourceFilesRecipe(query);
            case "properties.key" -> buildFindProperties(query);
            default -> throw new IllegalArgumentException("Unsupported symbol: " + query.symbol());
        };
    }

    private RecipeHolder buildFindProperties(Query query) {
        String propertyKey = query.keyValues().get("value");

        RecipeHolder recipeHolder = new RecipeHolder().withName("dev.snowdrop.mtool.openrewrite.ConditionToMatch")
                .withDisplayName("Search an application property").withDescription("Search an application property.");

        HashMap<String, String> fieldMappings = new HashMap<>();
        fieldMappings.put("propertyKey", propertyKey);

        recipeHolder.setRecipesList(List.of(
                new RecipeDefinition().withFullyQualifyRecipeName("org.openrewrite.properties.search.FindProperties")
                        .withFieldMappings(fieldMappings)));

        return recipeHolder;
    }

    private RecipeHolder buildFindAllJavaClassRecipe(Query query) {
        String annotationName = query.keyValues().get("name");

        RecipeHolder recipeHolder = new RecipeHolder().withName("dev.snowdrop.mtool.openrewrite.ConditionToMatch")
                .withDisplayName("Find all java classes").withDescription(
                        "Discovers all class declarations within a project, recording which files they appear in, their superclasses, and interfaces.");

        HashMap<String, String> fieldMappings = new HashMap<>();

        recipeHolder.setRecipesList(
                List.of(new RecipeDefinition().withFullyQualifyRecipeName("org.openrewrite.java.search.FindClassHierarchy")
                        .withFieldMappings(fieldMappings)));

        return recipeHolder;
    }

    private RecipeHolder buildSearchAnnotationRecipe(Query query) {
        String annotationName = query.keyValues().get("name");

        RecipeHolder recipeHolder = new RecipeHolder().withName("dev.snowdrop.mtool.openrewrite.ConditionToMatch")
                .withDisplayName("Search a Java annotation").withDescription("Search a Java annotation.");

        HashMap<String, String> fieldMappings = new HashMap<>();
        fieldMappings.put("annotationPattern", annotationName);
        fieldMappings.put("matchMetaAnnotations", Boolean.FALSE.toString());

        recipeHolder.setRecipesList(
                List.of(new RecipeDefinition().withFullyQualifyRecipeName("org.openrewrite.java.search.FindAnnotations")
                        .withFieldMappings(fieldMappings)));

        return recipeHolder;
    }

    private RecipeHolder buildFindSourceFilesRecipe(Query query) {
        String filePattern = query.keyValues().get("value");

        RecipeHolder recipeHolder = new RecipeHolder().withName("dev.snowdrop.mtool.openrewrite.ConditionToMatch")
                .withDisplayName("Find files within the code source").withDescription(
                        "Find files within the code source. Paths are always interpreted as relative to the repository root.");

        HashMap<String, String> fieldMappings = new HashMap<>();
        fieldMappings.put("filePattern", filePattern);

        recipeHolder.setRecipesList(List.of(new RecipeDefinition()
                .withFullyQualifyRecipeName("org.openrewrite.FindSourceFiles").withFieldMappings(fieldMappings)));

        return recipeHolder;
    }

    @Override
    public String getScannerType() {
        return "openrewrite";
    }

    @Override
    public boolean supports(Query query) {
        String symbol = query.symbol();
        String fileType = query.fileType();
        // Check the configuration to see if this query should use the Maven scanner
        return (fileType.contains("java") && symbol.contains("class"))
                || (fileType.contains("java") && symbol.contains("annotation"))
                || (fileType.contains("properties") && symbol.contains("key"))
                || (fileType.contains("source") && symbol.contains("file"));
    }

}