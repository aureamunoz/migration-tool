package dev.snowdrop.parser;

import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.BaseErrorListener;
import dev.snowdrop.mtool.parser.antlr.QueryParser;
import dev.snowdrop.mtool.parser.antlr.QueryLexer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.parser.QueryParserUtil;
import dev.snowdrop.mtool.parser.QueryVisitor;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Queries about the whole application, whatever its build file: application.buildtool
 */
public class QueryApplicationTest {

    private static List<Query> parse(String query) {
        QueryVisitor visitor = new QueryParserUtil().parseQuery(query);
        return visitor.getSimpleQueries().stream().toList();
    }

    @Test
    public void findApplicationBuildTool() {
        Assertions.assertEquals(List.of(new Query("application", "buildtool", "find", Map.of())),
                parse("find application.buildtool"));
    }

    @Test
    public void projectBuildToolIsMaven() {
        // The value without key uses the default key of the symbol: name
        Assertions.assertEquals(List.of(new Query("application", "buildtool", "find", Map.of("name", "Maven"))),
                parse("find application.buildtool is 'Maven'"));
    }

    @Test
    public void projectBuildToolAndPomFramework() {
        QueryVisitor visitor = new QueryParserUtil()
                .parseQuery("find application.buildtool is 'Maven' AND find pom.framework is 'spring-boot'");
        Assertions.assertEquals(List.of(
                new Query("application", "buildtool", "find", Map.of("name", "Maven")),
                new Query("pom", "framework", "find", Map.of("name", "spring-boot"))),
                visitor.getAndQueries().stream().toList());
    }

    @Test
    public void findApplicationFramework() {
        Assertions.assertEquals(List.of(new Query("application", "framework", "find", Map.of("name", "spring-boot"))),
                parse("find application.framework is 'spring-boot'"));
    }

    @Test
    public void findApplicationFrameworkVersion() {
        Assertions.assertEquals(List.of(new Query("application", "framework.version", "find", Map.of())),
                parse("find application.framework.version"));
    }

    @Test
    public void findApplicationJavaVersion() {
        Assertions.assertEquals(List.of(new Query("application", "java.version", "find", Map.of())),
                parse("find application.java.version"));
        // The value without key uses the default key of the symbol: version
        Assertions.assertEquals(List.of(new Query("application", "java.version", "find", Map.of("version", "21"))),
                parse("find application.java.version is '21'"));
    }

    /** The syntax errors of the lexer and the parser: ANTLR recovers from them, so the visitor alone does not show them. */
    private static List<String> syntaxErrors(String query) {
        List<String> errors = new ArrayList<>();
        BaseErrorListener listener = new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol, int line,
                    int charPositionInLine, String msg, RecognitionException e) {
                errors.add("line " + line + ":" + charPositionInLine + " " + msg);
            }
        };
        QueryLexer lexer = new QueryLexer(CharStreams.fromString(query));
        lexer.removeErrorListeners();
        lexer.addErrorListener(listener);
        QueryParser parser = new QueryParser(new CommonTokenStream(lexer));
        parser.removeErrorListeners();
        parser.addErrorListener(listener);
        parser.searchQuery();
        return errors;
    }

    @Test
    public void javaVersionHasNoSyntaxError() {
        // 'java' is also a fileType keyword: it must be accepted as a part of the symbol
        Assertions.assertEquals(List.of(), syntaxErrors("find application.java.version"));
        Assertions.assertEquals(List.of(), syntaxErrors("find application.java.version is '21'"));
        Assertions.assertEquals(List.of(), syntaxErrors("find pom.java.version"));
    }

    @Test
    public void applicationAsUnquotedValueHasNoSyntaxError() {
        // 'application' became a fileType keyword in #481
        Assertions.assertEquals(List.of(), syntaxErrors("find pom.dependency is (artifactId=application)"));
    }
}
