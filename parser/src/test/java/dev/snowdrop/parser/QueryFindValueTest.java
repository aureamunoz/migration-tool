package dev.snowdrop.parser;

import dev.snowdrop.mtool.model.parser.Query;
import dev.snowdrop.mtool.parser.QueryParserUtil;
import dev.snowdrop.mtool.parser.QueryVisitor;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * Queries which filter by value: {@code find java.<symbol> is 'X'}. The value is stored under the key "name" for every
 * Java symbol, so that the scanners read it the same way.
 */
public class QueryFindValueTest {

    private static Query parse(String text) {
        QueryVisitor visitor = new QueryParserUtil().parseQuery(text);
        List<Query> queries = visitor.getSimpleQueries().stream().toList();
        Assertions.assertEquals(1, queries.size());
        return queries.get(0);
    }

    @Test
    public void findJavaImportUsesTheNameKey() {
        Query query = parse("find java.import is 'org.springframework.kafka.*'");
        Assertions.assertEquals(new Query("java", "import", "find", Map.of("name", "org.springframework.kafka.*")), query);
    }

    @Test
    public void javaImportWithoutFindUsesTheNameKey() {
        Query query = parse("java.import is 'org.springframework.kafka.annotation.KafkaListener'");
        Assertions.assertEquals(
                new Query("java", "import", "", Map.of("name", "org.springframework.kafka.annotation.KafkaListener")), query);
    }

    @Test
    public void findJavaAnnotationUsesTheNameKey() {
        Query query = parse("find java.annotation is 'org.springframework.scheduling.annotation.Scheduled'");
        Assertions.assertEquals(
                new Query("java", "annotation", "find", Map.of("name", "org.springframework.scheduling.annotation.Scheduled")),
                query);
    }

    @Test
    public void findJavaInterfaceUsesTheNameKey() {
        Query query = parse("find java.interface is 'TaskRepository'");
        Assertions.assertEquals(new Query("java", "interface", "find", Map.of("name", "TaskRepository")), query);
    }
}
