package dev.snowdrop.mtool.scanner.treesitter;

import dev.snowdrop.mtool.model.parser.Query;
import io.roastedroot.treesitter.TreeSitterNode;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the tree-sitter matches of a Java query whose value matches ({@code find java.<symbol> is 'X'}). A query
 * with {@code all}, or without a value, keeps every match.
 * <ul>
 * <li>annotation, class, interface: the simple name of the value (without '@') must be the simple name of the match.</li>
 * <li>annotation with a FQN value: the annotation is written with this FQN, or the file imports it, or imports its
 * package with a wildcard. An annotation of the same package as the file, used without import, is not found.</li>
 * <li>class, interface with a FQN value: the file is in the package of the value.</li>
 * <li>import: an exact value matches the import, or a wildcard import of its package. A {@code pkg.*} value matches
 * every import of {@code pkg} and of its subpackages. Static imports count.</li>
 * </ul>
 */
final class ValueFilter {

    private static final String DEFAULT_KEY = "name";

    private final String symbol;
    private final String value;

    private ValueFilter(String symbol, String value) {
        this.symbol = symbol;
        this.value = value;
    }

    static ValueFilter of(Query query) {
        if (query.operation().contains("all")) {
            return new ValueFilter(query.symbol(), null);
        }
        return new ValueFilter(query.symbol(), valueOf(query.keyValues()));
    }

    private static String valueOf(Map<String, String> keyValues) {
        if (keyValues == null || keyValues.isEmpty()) {
            return null;
        }
        String value = keyValues.getOrDefault(DEFAULT_KEY, keyValues.values().iterator().next());
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Whether {@link #accepts} needs the package and the imports of the file.
     */
    boolean needsFileContext() {
        return value != null && isFqn() && !"import".equals(symbol);
    }

    /**
     * @param node the node captured by the tree-sitter query: the annotation, the name of the class or interface, or
     *        the import declaration
     * @param file the package and imports of the file, required when {@link #needsFileContext()}
     */
    boolean accepts(TreeSitterNode node, String source, FileContext file) {
        if (value == null) {
            return true;
        }
        return switch (symbol) {
            case "annotation" -> matchesAnnotation(annotationName(node, source), file);
            case "class", "interface" -> sameSimpleName(node.text(source))
                    && (!isFqn() || packageOf(fqn()).equals(file.packageName()));
            case "import" -> matchesImport(node, source);
            default -> true;
        };
    }

    private boolean matchesAnnotation(String writtenName, FileContext file) {
        if (!sameSimpleName(writtenName)) {
            return false;
        }
        if (!isFqn()) {
            return true;
        }
        if (writtenName.contains(".")) {
            return writtenName.equals(fqn());
        }
        return file.imports().contains(fqn()) || file.wildcardImports().contains(packageOf(fqn()));
    }

    /**
     * The FQN of an annotation query value, e.g. {@code jakarta.persistence.Entity}: every annotation accepted is of
     * this type. Null when the query has no value or a simple name.
     */
    String annotationFqn() {
        return "annotation".equals(symbol) && value != null && isFqn() ? fqn() : null;
    }

    private boolean isFqn() {
        return fqn().contains(".");
    }

    private String fqn() {
        return value.startsWith("@") ? value.substring(1) : value;
    }

    private static String packageOf(String fqn) {
        int lastDot = fqn.lastIndexOf('.');
        return lastDot < 0 ? "" : fqn.substring(0, lastDot);
    }

    private boolean sameSimpleName(String writtenName) {
        return writtenName != null && simpleName(value).equals(simpleName(writtenName));
    }

    private boolean matchesImport(TreeSitterNode declaration, String source) {
        TreeSitterNode nameNode = importedName(declaration);
        if (nameNode == null) {
            return false;
        }
        String imported = nameNode.text(source);
        if (value.endsWith(".*")) {
            String prefix = value.substring(0, value.length() - 2);
            return imported.equals(prefix) || imported.startsWith(prefix + ".");
        }
        if (isWildcard(declaration)) {
            return packageOf(value).equals(imported);
        }
        return imported.equals(value);
    }

    /**
     * The name of an annotation as written in the code: {@code Entity} or {@code jakarta.persistence.Entity}.
     */
    static String annotationName(TreeSitterNode annotation, String source) {
        for (int i = 0; i < annotation.namedChildCount(); i++) {
            TreeSitterNode child = annotation.namedChild(i);
            if ("identifier".equals(child.type()) || "scoped_identifier".equals(child.type())) {
                return child.text(source);
            }
        }
        return null;
    }

    /**
     * The imported name of an import declaration, without the {@code .*} of a wildcard import.
     */
    static TreeSitterNode importedName(TreeSitterNode declaration) {
        for (int i = 0; i < declaration.namedChildCount(); i++) {
            TreeSitterNode child = declaration.namedChild(i);
            if ("scoped_identifier".equals(child.type())) {
                return child;
            }
        }
        return null;
    }

    private static boolean isWildcard(TreeSitterNode declaration) {
        for (int i = 0; i < declaration.namedChildCount(); i++) {
            if ("asterisk".equals(declaration.namedChild(i).type())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The package and the imports of a Java file. Static imports are kept with the others: a FQN value never names a
     * static member, so they do no harm.
     */
    record FileContext(String packageName, Set<String> imports, Set<String> wildcardImports) {

        static FileContext of(TreeSitterNode compilationUnit, String source) {
            String packageName = "";
            Set<String> imports = new HashSet<>();
            Set<String> wildcardImports = new HashSet<>();
            for (int i = 0; i < compilationUnit.namedChildCount(); i++) {
                TreeSitterNode child = compilationUnit.namedChild(i);
                if ("package_declaration".equals(child.type())) {
                    packageName = packageName(child, source);
                } else if ("import_declaration".equals(child.type())) {
                    TreeSitterNode name = importedName(child);
                    if (name != null) {
                        (isWildcard(child) ? wildcardImports : imports).add(name.text(source));
                    }
                }
            }
            return new FileContext(packageName, imports, wildcardImports);
        }

        private static String packageName(TreeSitterNode declaration, String source) {
            for (int i = 0; i < declaration.namedChildCount(); i++) {
                TreeSitterNode child = declaration.namedChild(i);
                if ("scoped_identifier".equals(child.type()) || "identifier".equals(child.type())) {
                    return child.text(source);
                }
            }
            return "";
        }
    }

    static String simpleName(String name) {
        String withoutAt = name.startsWith("@") ? name.substring(1) : name;
        return withoutAt.substring(withoutAt.lastIndexOf('.') + 1);
    }
}
