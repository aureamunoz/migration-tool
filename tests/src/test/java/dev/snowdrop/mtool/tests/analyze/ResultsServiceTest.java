package dev.snowdrop.mtool.tests.analyze;

import dev.snowdrop.mtool.analyze.reporting.ResultsService;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.match.AnnotationMatch;
import dev.snowdrop.mtool.model.analyze.match.DependencyMatch;
import dev.snowdrop.mtool.model.analyze.match.FileContentMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import dev.snowdrop.mtool.model.analyze.match.RecipeMatch;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ResultsServiceTest {

    @BeforeAll
    static void initConfig() {
        System.setProperty("analyzer.rules.repo_url", "https://example.com/rules/%s.yaml");
    }

    // -----------------------------------------------------------------
    // generateScanDataTable
    // -----------------------------------------------------------------

    @Test
    void generateScanDataTableEmptyResults() {
        ResultsService service = new ResultsService();
        Map<String, List<Result>> results = Map.of("java:annotation", List.of());

        List<String[]> table = service.generateScanDataTable(results);

        assertThat(table).hasSize(1);
        assertThat(table.get(0)[0]).isEqualTo("java:annotation");
        assertThat(table.get(0)[1]).isEqualTo("No match found");
    }

    @Test
    void generateScanDataTableNullValueTreatedAsEmpty() {
        ResultsService service = new ResultsService();
        Map<String, List<Result>> results = new LinkedHashMap<>();
        results.put("html:", null);

        List<String[]> table = service.generateScanDataTable(results);

        assertThat(table).hasSize(1);
        assertThat(table.get(0)[1]).isEqualTo("No match found");
    }

    @Test
    void generateScanDataTableSingleTreeSitterResult() {
        ResultsService service = new ResultsService();
        AnnotationMatch match = new AnnotationMatch("Controller", "org.springframework.stereotype.Controller", Map.of(),
                Location.of("src/main/java/Foo.java", 1, 1));
        Result r = new Result("java-annotation", "treesitter", match);

        List<String[]> table = service.generateScanDataTable(Map.of("java:annotation", List.of(r)));

        assertThat(table).hasSize(1);
        assertThat(table.get(0)[0]).isEqualTo("java:annotation");
        assertThat(table.get(0)[1]).isEqualTo(match.toString());
    }

    @Test
    void generateScanDataTableMultipleResultsJoinedWithSeparator() {
        ResultsService service = new ResultsService();
        Result r1 = new Result("dep-1", "maven",
                new DependencyMatch("org.springframework", "spring-web", null, Location.of("pom.xml", 5)));
        Result r2 = new Result("dep-2", "maven",
                new DependencyMatch("org.springframework", "spring-core", null, Location.of("pom.xml", 12)));

        List<String[]> table = service.generateScanDataTable(Map.of("pom:dependency", List.of(r1, r2)));

        assertThat(table).hasSize(1);
        String details = table.get(0)[1];
        assertThat(details).contains("pom.xml:5 | org.springframework:spring-web");
        assertThat(details).contains("pom.xml:12 | org.springframework:spring-core");
        assertThat(details).contains("\n--- result ---\n");
    }

    @Test
    void generateScanDataTableSortedByQueryKey() {
        ResultsService service = new ResultsService();
        Map<String, List<Result>> results = new LinkedHashMap<>();
        results.put("pom:dependency", List.of(new Result("d1", "maven", text("pom.xml"))));
        results.put("java:annotation", List.of(new Result("a1", "treesitter", text("Foo.java"))));
        results.put("html:", List.of(new Result("h1", "treesitter", text("index.html"))));

        List<String[]> table = service.generateScanDataTable(results);

        assertThat(table).hasSize(3);
        assertThat(table.get(0)[0]).isEqualTo("html:");
        assertThat(table.get(1)[0]).isEqualTo("java:annotation");
        assertThat(table.get(2)[0]).isEqualTo("pom:dependency");
    }

    // -----------------------------------------------------------------
    // generateDataTable (Map<String, List<Result>> overload)
    // -----------------------------------------------------------------

    @Test
    void generateDataTableWithoutSourceNorTargetProducesEmptyMigrationColumn() {
        ResultsService service = new ResultsService();
        Result r = new Result("a1", "treesitter", text("some-file"));

        List<String[]> table = service.generateDataTable(Map.of("rule-1", List.of(r)));

        assertThat(table).hasSize(1);
        assertThat(table.get(0)[0]).isEqualTo("rule-1");
        assertThat(table.get(0)[1]).isEmpty();
        assertThat(table.get(0)[2]).isEqualTo("Yes");
        assertThat(table.get(0)[3]).isEqualTo(text("some-file").toString());
    }

    @Test
    void generateDataTableWithSourceAndTargetFormatsCorrectly() {
        ResultsService service = new ResultsService("springboot", "quarkus");
        Result r = new Result("a1", "treesitter", text("some-file"));

        List<String[]> table = service.generateDataTable(Map.of("rule-1", List.of(r)));

        assertThat(table).hasSize(1);
        assertThat(table.get(0)[1]).isEqualTo("springboot -> quarkus");
    }

    @Test
    void generateDataTableEmptyResultsShowsNoMatch() {
        ResultsService service = new ResultsService("springboot", "quarkus");

        List<String[]> table = service.generateDataTable(Map.of("rule-1", List.of()));

        assertThat(table).hasSize(1);
        assertThat(table.get(0)[2]).isEqualTo("No");
        assertThat(table.get(0)[3]).isEqualTo("No match found");
    }

    @Test
    void generateScanDataTableRecipeMatchUsesRecipeWording() {
        ResultsService service = new ResultsService();
        RecipeMatch match = new RecipeMatch("org.openrewrite.FindSourceFiles", null,
                new Location("pom.xml", null, null, "<project>", null));

        List<String[]> table = service
                .generateScanDataTable(Map.of("source:file", List.of(new Result("s1", "openrewrite", match))));

        assertThat(table.get(0)[1])
                .isEqualTo("Find '<project>' in file: pom.xml using the recipe: \"org.openrewrite.FindSourceFiles\"");
    }

    private static FileContentMatch text(String file) {
        return new FileContentMatch(new Location(file, null, null, "text", "line"));
    }
}
