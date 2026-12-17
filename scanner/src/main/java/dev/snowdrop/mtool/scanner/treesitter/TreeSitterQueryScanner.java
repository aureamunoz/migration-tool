package dev.snowdrop.mtool.scanner.treesitter;

import dev.snowdrop.mtool.model.analyze.match.AnnotationMatch;
import dev.snowdrop.mtool.scanner.utils.JavaNames;
import dev.snowdrop.mtool.model.analyze.match.DependencyMatch;
import dev.snowdrop.mtool.model.analyze.match.FileContentMatch;
import dev.snowdrop.mtool.model.analyze.match.JavaTypeMatch;
import dev.snowdrop.mtool.scanner.treesitter.index.JavaTypeExtractor;
import dev.snowdrop.mtool.model.java.JavaTypeKind;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.analyze.match.Position;
import dev.snowdrop.mtool.model.analyze.Config;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.scanner.QueryScanner;
import io.roastedroot.treesitter.Language;
import io.roastedroot.treesitter.TreeSitter;
import io.roastedroot.treesitter.TreeSitterNode;
import io.roastedroot.treesitter.TreeSitterParser;
import io.roastedroot.treesitter.TreeSitterQuery;
import io.roastedroot.treesitter.TreeSitterQueryResult;
import io.roastedroot.treesitter.TreeSitterTree;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

public class TreeSitterQueryScanner implements QueryScanner {

    private static final Logger logger = Logger.getLogger(TreeSitterQueryScanner.class);

    private static final String SCANNER_TYPE = "treesitter";

    private static final String JAVA_ALL_ANNOTATION_QUERY = """
            (marker_annotation) @annotation_name
            (annotation) @annotation_name
            """;

    // The whole declaration is captured, to see a wildcard import. The result shows only its scoped_identifier.
    private static final String JAVA_ALL_IMPORT_QUERY = """
            (import_declaration
               (scoped_identifier)
             ) @import_declaration
            """;

    private static final String JAVA_ALL_CLASS_QUERY = "(class_declaration name: (identifier) @class_name)";

    private static final String JAVA_ALL_INTERFACE_QUERY = "(interface_declaration name: (identifier) @interface_name)";

    private static final String PROPERTIES_ALL_QUERY = "(property (key) (value)) @property";

    private static final String HTML_ALL_QUERY = """
             (element
               (start_tag
                 (tag_name) @tag.html (#eq? @tag.html "html")
               )
             )
            """;

    private static final String POM_DEPENDENCY_QUERY = """
            (element
              (STag . (Name) @tag.dep (#match? @tag.dep "(dependency|parent)"))
              (content
                (element
                  (STag . (Name) @tag.g (#eq? @tag.g "groupId"))
                  (content . (CharData) @group.id))
                (element
                  (STag . (Name) @tag.a (#eq? @tag.a "artifactId"))
                  (content . (CharData) @artifact.id))
              )) @dependency.block
            """;

    private static String JAVA_SOURCE_GLOB_PATTERN = "glob:**/src/{main,test}/java/**/*.java";
    private static String PROPERTIES_SOURCE_GLOB_PATTERN = "glob:**/src/{main,test}/resources/*.properties";
    private static String WEB_SOURCE_GLOB_PATTERN = "glob:**/src/{main,test}/resources/**/*.{html,htm}";

    @Override
    public String getScannerType() {
        return SCANNER_TYPE;
    }

    /**
     * A query is supported when it asks for everything ({@code find all java.class}) or, for the Java symbols that can
     * be filtered, when it has a value ({@code find java.annotation is 'RestController'}, with or without
     * {@code find}). A query with neither {@code all} nor a value ({@code find java.annotation}) is ambiguous and not
     * supported.
     */
    @Override
    public boolean supports(Query query) {
        String fileType = query.fileType();
        String symbol = query.symbol();

        if (query.operation().contains("all")) {
            return isJavaSymbol(fileType, symbol) ||
                    fileType.equals("pom") && symbol.equals("dependency") ||
                    fileType.equals("properties") && symbol.isEmpty() ||
                    fileType.equals("html") && symbol.isEmpty();
        }
        return isJavaSymbol(fileType, symbol) && query.keyValues() != null && !query.keyValues().isEmpty();
    }

    /**
     * The Java symbols scanned by this scanner, which can also be filtered by value.
     */
    private static boolean isJavaSymbol(String fileType, String symbol) {
        return fileType.equals("java") && (symbol.equals("annotation") || symbol.equals("class")
                || symbol.equals("import") || symbol.equals("interface"));
    }

    @Override
    public List<Result> scansCodeFor(Config config, Query query) {
        String key = query.fileType() + "." + query.symbol();
        logger.infof("TreeSitter scanner executing for query %s", key);

        if (query.fileType().equals("properties")) {
            return scanSourceFiles(config, query, PROPERTIES_ALL_QUERY, PROPERTIES_SOURCE_GLOB_PATTERN, Language.PROPERTIES);
        }

        if (query.fileType().equals("html")) {
            return scanSourceFiles(config, query, HTML_ALL_QUERY, WEB_SOURCE_GLOB_PATTERN, Language.HTML);
        }

        return switch (key) {
            case "java.class" -> scanSourceFiles(config, query, JAVA_ALL_CLASS_QUERY, JAVA_SOURCE_GLOB_PATTERN, Language.JAVA);
            case "java.interface" ->
                scanSourceFiles(config, query, JAVA_ALL_INTERFACE_QUERY, JAVA_SOURCE_GLOB_PATTERN, Language.JAVA);
            case "java.annotation" ->
                scanSourceFiles(config, query, JAVA_ALL_ANNOTATION_QUERY, JAVA_SOURCE_GLOB_PATTERN, Language.JAVA);
            case "java.import" ->
                scanSourceFiles(config, query, JAVA_ALL_IMPORT_QUERY, JAVA_SOURCE_GLOB_PATTERN, Language.JAVA);
            case "pom.dependency" -> scanPomDependencies(config, query);
            default -> throw new IllegalArgumentException("Unsupported query: " + key);
        };
    }

    @Override
    @Deprecated
    public List<Result> executeQueries(Config config, Set<Query> queries) {
        return List.of();
    }

    private List<Result> scanSourceFiles(Config config, Query query, String treeSitterQuery, String globPattern,
            Language language) {
        List<Result> matches = new ArrayList<>();
        ValueFilter filter = ValueFilter.of(query);
        List<Path> sourceFiles = findFiles(Paths.get(config.appPath()), globPattern);
        try (TreeSitter ts = TreeSitter.create();
                TreeSitterParser parser = ts.newParser(language);
                TreeSitterQuery tsQuery = ts.newQuery(language, treeSitterQuery)) {

            for (Path javaFile : sourceFiles) {
                String source = Files.readString(javaFile);

                try (TreeSitterTree tree = parser.parseString(source)) {
                    // The imports also resolve the FQN of the annotations found
                    ValueFilter.FileContext file = filter.needsFileContext() || "annotation".equals(query.symbol())
                            ? ValueFilter.FileContext.of(tree.rootNode(), source)
                            : null;
                    List<TreeSitterQueryResult> results = tsQuery.exec(tree.rootNode(), source).stream()
                            .filter(result -> filter.accepts(result.node(), source, file))
                            .toList();
                    byte[] sourceBytes = source.getBytes(StandardCharsets.UTF_8);
                    if ("class".equals(query.symbol()) || "interface".equals(query.symbol())) {
                        matches.addAll(generateTypeMatches(results, query, tree.rootNode(), source, sourceBytes,
                                config.appPath(), javaFile));
                    } else if ("annotation".equals(query.symbol())) {
                        matches.addAll(generateAnnotationMatches(results, query, source, sourceBytes, config.appPath(),
                                javaFile, file, filter.annotationFqn()));
                    } else {
                        matches.addAll(generateMatchesFromResults(results, query, sourceBytes, config.appPath(), javaFile));
                    }
                }
            }
        } catch (IOException e) {
            logger.errorf("Error scanning source files for %s: %s", query.symbol(), e.getMessage());
        }

        logger.infof("Found %d %s matches", matches.size(), query.symbol());
        return matches;
    }

    private List<Result> scanPomDependencies(Config config, Query query) {
        String gavs = query.keyValues().get("gavs");
        String targetGroupId = null;
        String targetArtifactId = null;
        boolean matchAll = (gavs == null || gavs.isBlank());

        if (!matchAll) {
            String[] gavParts = gavs.split(":");
            targetGroupId = gavParts.length > 0 ? gavParts[0] : null;
            targetArtifactId = gavParts.length > 1 ? gavParts[1] : null;
        }

        List<Result> matches = new ArrayList<>();
        List<Path> pomFiles = findFiles(Paths.get(config.appPath()), "glob:**/pom.xml");

        try (TreeSitter ts = TreeSitter.create();
                TreeSitterParser parser = ts.newParser(Language.XML)) {

            for (Path pomFile : pomFiles) {
                String source = Files.readString(pomFile);
                byte[] sourceBytes = source.getBytes(StandardCharsets.UTF_8);

                try (TreeSitterTree tree = parser.parseString(source);
                        TreeSitterQuery tsQuery = ts.newQuery(Language.XML, POM_DEPENDENCY_QUERY)) {

                    List<TreeSitterQueryResult> results = tsQuery.exec(tree.rootNode(), source);

                    String currentGroupId = null;
                    String currentArtifactId = null;
                    TreeSitterNode blockNode = null;

                    for (TreeSitterQueryResult result : results) {
                        switch (result.name()) {
                            case "dependency.block" -> blockNode = result.node();
                            case "group.id" -> currentGroupId = source.substring(
                                    result.node().startByte(), result.node().endByte()).trim();
                            case "artifact.id" -> {
                                currentArtifactId = source.substring(
                                        result.node().startByte(), result.node().endByte()).trim();

                                if (blockNode != null
                                        && (matchAll || matchesGav(currentGroupId, currentArtifactId, targetGroupId,
                                                targetArtifactId))) {
                                    String relativePath = Paths.get(config.appPath()).relativize(pomFile).toString();
                                    // The block spans several lines: its start and end, without its text
                                    Location block = location(relativePath, blockNode, sourceBytes);
                                    matches.add(new Result(
                                            query.fileType() + "-" + query.symbol(),
                                            SCANNER_TYPE,
                                            new DependencyMatch(currentGroupId, currentArtifactId, null,
                                                    new Location(block.file(), block.start(), block.end()))));
                                }

                                currentGroupId = null;
                                currentArtifactId = null;
                                blockNode = null;
                            }
                        }
                    }
                }
            }
        } catch (IOException e) {
            logger.errorf("Error scanning POM files for dependencies: %s", e.getMessage());
        }

        logger.infof("Found %d dependency matches for '%s'", matches.size(), matchAll ? "all" : gavs);
        return matches;
    }

    private boolean matchesGav(String groupId, String artifactId, String targetGroupId, String targetArtifactId) {
        if (groupId == null) {
            return false;
        }
        boolean groupMatch = targetGroupId.equals(groupId);
        if (targetArtifactId == null || targetArtifactId.isEmpty()) {
            return groupMatch;
        }
        return groupMatch && targetArtifactId.equals(artifactId);
    }

    private List<Result> generateAnnotationMatches(List<TreeSitterQueryResult> results, Query query, String source,
            byte[] sourceBytes, String appPath, Path filePath, ValueFilter.FileContext file, String queryFqn) {
        List<Result> matches = new ArrayList<>();
        String relativePath = Paths.get(appPath).relativize(filePath).toString();

        for (TreeSitterQueryResult result : results) {
            matches.add(new Result(
                    query.fileType() + "-" + query.symbol(),
                    SCANNER_TYPE,
                    parseAnnotationNode(result.node(), source, file, queryFqn,
                            location(relativePath, result.node(), sourceBytes))));
        }
        return matches;
    }

    /**
     * @param queryFqn the FQN of the query value, e.g. {@code find java.annotation is 'jakarta.persistence.Entity'}:
     *        the filter only keeps the annotations of this type, also when the file imports its package with a
     *        wildcard; null when the query value is a simple name
     */
    private AnnotationMatch parseAnnotationNode(TreeSitterNode node, String source, ValueFilter.FileContext file,
            String queryFqn, Location location) {
        // The simple name, also for an annotation written with its FQN (a scoped_identifier)
        String writtenName = ValueFilter.annotationName(node, source);
        String annotationName = writtenName == null ? "" : ValueFilter.simpleName(writtenName);
        String fqn = JavaNames.qualifyAnnotation(writtenName, file.imports());
        if (fqn == null) {
            fqn = queryFqn;
        }
        Map<String, String> arguments = new LinkedHashMap<>();

        for (int i = 0; i < node.namedChildCount(); i++) {
            TreeSitterNode child = node.namedChild(i);
            if ("annotation_argument_list".equals(child.type())) {
                extractArguments(child, source, arguments);
            }
        }

        return new AnnotationMatch(annotationName, fqn, arguments, location);
    }

    private void extractArguments(TreeSitterNode argListNode, String source, Map<String, String> arguments) {
        for (int i = 0; i < argListNode.namedChildCount(); i++) {
            TreeSitterNode child = argListNode.namedChild(i);
            if ("element_value_pair".equals(child.type()) && child.namedChildCount() >= 2) {
                String key = child.namedChild(0).text(source);
                String value = child.namedChild(1).text(source);
                arguments.put(key, value);
            } else if (!"element_value_pair".equals(child.type())) {
                arguments.put("value", child.text(source));
            }
        }
    }

    /**
     * The types matched (their name node): their FQN, kind, superclass and interfaces, from the declaration of the type.
     */
    private List<Result> generateTypeMatches(List<TreeSitterQueryResult> results, Query query, TreeSitterNode root,
            String source, byte[] sourceBytes, String appPath, Path filePath) {
        String relativePath = Paths.get(appPath).relativize(filePath).toString();
        ValueFilter.FileContext file = ValueFilter.FileContext.of(root, source);
        Map<Integer, JavaTypeMatch> types = new HashMap<>();
        indexTypes(root, source, file.packageName().isEmpty() ? "" : file.packageName() + ".", file, types);

        List<Result> matches = new ArrayList<>();
        for (TreeSitterQueryResult result : results) {
            JavaTypeMatch type = types.get(result.node().startByte());
            if (type == null) {
                continue;
            }
            matches.add(new Result(query.fileType() + "-" + query.symbol(), SCANNER_TYPE,
                    new JavaTypeMatch(type.name(), type.kind(), type.superclass(), type.interfaces(),
                            location(relativePath, result.node(), sourceBytes))));
        }
        return matches;
    }

    /**
     * Indexes the type declarations of the tree by the start of their name: the nested types have the name of their
     * outer type as prefix. The location is set by {@link #generateTypeMatches}.
     */
    private static void indexTypes(TreeSitterNode node, String source, String prefix, ValueFilter.FileContext file,
            Map<Integer, JavaTypeMatch> types) {
        String childPrefix = prefix;
        JavaTypeKind kind = JavaTypeExtractor.nodeTypeToKind(node.type());
        TreeSitterNode name = kind == null ? null : JavaTypeExtractor.findNamedChild(node, "identifier");
        if (name != null) {
            String fqn = prefix + name.text(source);
            String superclass = JavaTypeExtractor.extractSuperclass(node, source);
            List<String> interfaces = JavaTypeExtractor.extractInterfaces(node, source, kind).stream()
                    .map(i -> resolve(i, file)).toList();
            types.put(name.startByte(), new JavaTypeMatch(fqn, kind, superclass == null ? null : resolve(superclass, file),
                    interfaces, null));
            childPrefix = fqn + ".";
        }
        for (int i = 0; i < node.namedChildCount(); i++) {
            indexTypes(node.namedChild(i), source, childPrefix, file, types);
        }
    }

    /**
     * The FQN of a type name written in the file when the file imports it, otherwise the name as written.
     */
    private static String resolve(String name, ValueFilter.FileContext file) {
        return Objects.requireNonNullElse(JavaNames.qualify(name, file.imports()), name);
    }

    private List<Result> generateMatchesFromResults(List<TreeSitterQueryResult> results, Query query, byte[] sourceBytes,
            String appPath, Path filePath) {
        List<Result> matches = new ArrayList<>();
        for (TreeSitterQueryResult result : results) {
            TreeSitterNode node = "import".equals(query.symbol()) ? ValueFilter.importedName(result.node()) : result.node();
            String relativePath = Paths.get(appPath).relativize(filePath).toString();
            matches.add(new Result(
                    query.fileType() + "-" + query.symbol(),
                    SCANNER_TYPE,
                    new FileContentMatch(location(relativePath, node, sourceBytes))));
        }
        return matches;
    }

    /**
     * The location of a node: its start and end (exclusive), 1-based, its source and the line where it starts (trimmed).
     * <p>
     * Tree-sitter counts the columns in bytes (UTF-8): they are converted to characters, as shown by the editors.
     */
    static Location location(String file, TreeSitterNode node, byte[] source) {
        int startLine = node.startByte() - node.startColumn();
        int endLine = node.endByte() - node.endColumn();
        Position start = new Position(node.startRow() + 1, chars(source, startLine, node.startByte()) + 1);
        Position end = new Position(node.endRow() + 1, chars(source, endLine, node.endByte()) + 1);
        String text = new String(source, node.startByte(), node.endByte() - node.startByte(), StandardCharsets.UTF_8);
        int lineEnd = startLine;
        while (lineEnd < source.length && source[lineEnd] != '\n') {
            lineEnd++;
        }
        String lineContent = new String(source, startLine, lineEnd - startLine, StandardCharsets.UTF_8).trim();
        return new Location(file, start, end, text, lineContent);
    }

    /**
     * The number of characters of the bytes [from, to[ of the UTF-8 source.
     */
    private static int chars(byte[] source, int from, int to) {
        return new String(source, from, to - from, StandardCharsets.UTF_8).length();
    }

    private List<Path> findFiles(Path startPath, String globPattern) {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(startPath)) {
            var matcher = java.nio.file.FileSystems.getDefault().getPathMatcher(globPattern);
            paths.filter(Files::isRegularFile)
                    .filter(p -> matcher.matches(p))
                    .forEach(files::add);
        } catch (IOException e) {
            logger.errorf("Error walking file tree from %s: %s", startPath, e.getMessage());
        }
        return files;
    }
}
