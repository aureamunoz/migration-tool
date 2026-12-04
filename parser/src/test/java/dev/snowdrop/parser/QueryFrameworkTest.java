package dev.snowdrop.parser;

import java.util.List;
import java.util.Map;

import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.parser.QueryParserUtil;
import dev.snowdrop.mtool.parser.QueryVisitor;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Queries about the framework (spring-boot, spring, quarkus) used by the application and its version: the symbol can
 * have several parts separated by a dot, e.g. pom.framework.version
 */
public class QueryFrameworkTest {

    private static List<Query> parse(String query) {
        QueryVisitor visitor = new QueryParserUtil().parseQuery(query);
        return visitor.getSimpleQueries().stream().toList();
    }

    @Test
    public void findPomFramework() {
        Assertions.assertEquals(List.of(new Query("pom", "framework", "find", Map.of())), parse("find pom.framework"));
    }

    @Test
    public void findPomFrameworkVersion() {
        Assertions.assertEquals(List.of(new Query("pom", "framework.version", "find", Map.of())),
                parse("find pom.framework.version"));
    }

    @Test
    public void pomFrameworkIsSpringBoot() {
        // The value without key uses the default key of the symbol: name
        Assertions.assertEquals(List.of(new Query("pom", "framework", "", Map.of("name", "spring-boot"))),
                parse("pom.framework is 'spring-boot'"));
    }

    @Test
    public void findPomFrameworkVersionIsSpringBoot() {
        Assertions.assertEquals(List.of(new Query("pom", "framework.version", "find", Map.of("name", "spring-boot"))),
                parse("find pom.framework.version is 'spring-boot'"));
    }

    @Test
    public void pomFrameworkVersionWithKey() {
        Assertions.assertEquals(List.of(new Query("pom", "framework.version", "", Map.of("name", "quarkus"))),
                parse("pom.framework.version is (name='quarkus')"));
    }

    @Test
    public void pomFrameworkWithOrOperator() {
        QueryVisitor visitor = new QueryParserUtil()
                .parseQuery("pom.framework is 'spring-boot' OR pom.framework is 'quarkus'");
        Assertions.assertEquals(2, visitor.getOrQueries().size(), visitor.getOrQueries().toString());
        Assertions.assertTrue(visitor.getOrQueries()
                .contains(new Query("pom", "framework", "", Map.of("name", "spring-boot"))));
        Assertions.assertTrue(visitor.getOrQueries()
                .contains(new Query("pom", "framework", "", Map.of("name", "quarkus"))));
    }

    @Test
    public void singleSymbolQueriesAreUnchanged() {
        Assertions.assertEquals(List.of(new Query("pom", "dependency", "", Map.of("gavs",
                "org.springframework.boot:spring-boot-starter-parent"))),
                parse("pom.dependency is (gavs='org.springframework.boot:spring-boot-starter-parent')"));
        Assertions.assertEquals(List.of(new Query("java", "annotation", "find all", Map.of())),
                parse("find all java.annotation"));
    }
}
