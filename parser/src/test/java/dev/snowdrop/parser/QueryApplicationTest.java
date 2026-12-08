package dev.snowdrop.parser;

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
}
