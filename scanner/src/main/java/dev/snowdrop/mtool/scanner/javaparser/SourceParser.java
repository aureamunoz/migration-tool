package dev.snowdrop.mtool.scanner.javaparser;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseProblemException;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ParserConfiguration.LanguageLevel;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.AnnotationExpr;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Parses Java sources with a recent language level.
 * {@code StaticJavaParser} is not used: its configuration is global and defaults to a level which rejects records,
 * sealed classes and pattern matching.
 */
public final class SourceParser {

    public static final LanguageLevel LANGUAGE_LEVEL = LanguageLevel.JAVA_25;

    private SourceParser() {
    }

    public static CompilationUnit parse(String sourceCode) {
        return result(newParser().parse(sourceCode));
    }

    public static CompilationUnit parse(Path sourceFile) throws IOException {
        return result(newParser().parse(sourceFile));
    }

    public static AnnotationExpr parseAnnotation(String annotation) {
        return result(newParser().parseAnnotation(annotation));
    }

    private static JavaParser newParser() {
        return new JavaParser(new ParserConfiguration().setLanguageLevel(LANGUAGE_LEVEL));
    }

    private static <T> T result(ParseResult<T> result) {
        if (!result.isSuccessful() || result.getResult().isEmpty()) {
            throw new ParseProblemException(result.getProblems());
        }
        return result.getResult().get();
    }
}
