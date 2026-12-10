package dev.snowdrop.mtool.scanner.treesitter;

import dev.snowdrop.mtool.model.parser.Query;
import io.roastedroot.treesitter.TreeSitterNode;

import java.util.Map;

/**
 * Keeps the tree-sitter matches of a Java query whose value matches ({@code find java.<symbol> is 'X'}). A query
 * with {@code all}, or without a value, keeps every match.
 * <ul>
 * <li>annotation, class, interface: the simple name of the value (without '@') must be the simple name of the match.</li>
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
     * @param node the node captured by the tree-sitter query: the annotation, the name of the class or interface, or
     *        the import declaration
     */
    boolean accepts(TreeSitterNode node, String source) {
        if (value == null) {
            return true;
        }
        return switch (symbol) {
            case "annotation" -> sameSimpleName(annotationName(node, source));
            case "class", "interface" -> sameSimpleName(node.text(source));
            case "import" -> matchesImport(node, source);
            default -> true;
        };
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
            int lastDot = value.lastIndexOf('.');
            return lastDot > 0 && value.substring(0, lastDot).equals(imported);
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

    static String simpleName(String name) {
        String withoutAt = name.startsWith("@") ? name.substring(1) : name;
        return withoutAt.substring(withoutAt.lastIndexOf('.') + 1);
    }
}
