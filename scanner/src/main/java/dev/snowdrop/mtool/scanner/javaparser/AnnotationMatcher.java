package dev.snowdrop.mtool.scanner.javaparser;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;

/**
 * Matches an annotation of a source against a pattern.
 * <ul>
 * <li>A simple name pattern ({@code Transactional}) matches the annotations of this name, whatever their package.</li>
 * <li>A fully qualified pattern ({@code @org.springframework.transaction.annotation.Transactional}) matches an
 * annotation only when it resolves to this type: a written fully qualified name, or a simple name imported (single
 * import or wildcard), declared in the same package or in {@code java.lang}. Two annotations with the same simple name
 * but another package (e.g. {@code jakarta.transaction.Transactional}) do not match.</li>
 * </ul>
 */
public final class AnnotationMatcher {

    private AnnotationMatcher() {
    }

    public static boolean matches(AnnotationExpr annotation, String pattern) {
        String clean = pattern.startsWith("@") ? pattern.substring(1) : pattern;
        String name = annotation.getNameAsString();

        if (!clean.contains(".")) {
            return name.equals(clean) || name.endsWith("." + clean);
        }
        if (name.contains(".")) {
            return name.equals(clean);
        }

        String simpleName = simpleName(clean);
        if (!name.equals(simpleName)) {
            return false;
        }
        String packageName = clean.substring(0, clean.lastIndexOf('.'));
        return annotation.findCompilationUnit()
                .map(cu -> resolvesTo(cu, simpleName, packageName, clean))
                .orElse(true);
    }

    private static boolean resolvesTo(CompilationUnit cu, String simpleName, String packageName, String fqn) {
        // An explicit import of this simple name decides, e.g. jakarta.transaction.Transactional is not the Spring one
        for (ImportDeclaration imp : cu.getImports()) {
            if (!imp.isStatic() && !imp.isAsterisk() && simpleName(imp.getNameAsString()).equals(simpleName)) {
                return imp.getNameAsString().equals(fqn);
            }
        }
        if (packageName.equals("java.lang")) {
            return true;
        }
        if (cu.getPackageDeclaration().map(p -> p.getNameAsString().equals(packageName)).orElse(false)) {
            return true;
        }
        return cu.getImports().stream()
                .anyMatch(imp -> !imp.isStatic() && imp.isAsterisk() && imp.getNameAsString().equals(packageName));
    }

    private static String simpleName(String name) {
        return name.substring(name.lastIndexOf('.') + 1);
    }
}
