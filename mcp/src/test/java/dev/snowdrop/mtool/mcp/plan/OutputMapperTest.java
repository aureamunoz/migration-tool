package dev.snowdrop.mtool.mcp.plan;

import java.util.List;
import java.util.stream.IntStream;

import dev.snowdrop.mtool.mcp.plan.AnalyzePlan.MapTo;
import dev.snowdrop.mtool.mcp.plan.OutputMapper.Output;
import dev.snowdrop.mtool.model.analyze.Result;
import dev.snowdrop.mtool.model.analyze.match.AnnotationMatch;
import dev.snowdrop.mtool.model.analyze.match.BuildToolMatch;
import dev.snowdrop.mtool.model.analyze.match.FrameworkMatch;
import dev.snowdrop.mtool.model.analyze.match.Location;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * F2 of #472: the value written to a field of migration-spec.yaml from the matches of a plan query.
 */
class OutputMapperTest {

    private static final String TO = "some.field";

    private static Output map(String from, List<Result> matches) {
        return OutputMapper.map(new MapTo(from, TO), matches);
    }

    private static Result framework(String name, String version) {
        return new Result("application-framework.version", "application",
                new FrameworkMatch(name, version, Location.of("pom.xml", 13), "parent"));
    }

    private static List<Result> annotations(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new Result("java-annotation", "treesitter",
                        new AnnotationMatch("Service", null, null, Location.of("S" + i + ".java", 3))))
                .toList();
    }

    @Test
    void exists() {
        assertEquals(new Output(TO, false, null), map("exists", List.of()));
        assertEquals(new Output(TO, true, null), map("exists", annotations(1)));
        assertEquals(new Output(TO, true, null), map("exists", annotations(3)));
    }

    @Test
    void count() {
        assertEquals(new Output(TO, 0, null), map("count", List.of()));
        assertEquals(new Output(TO, 3, null), map("count", annotations(3)));
    }

    @Test
    void complexity() {
        // Levels of planning.md (quarkusio/skills): < 10 low, 10-50 medium, > 50 high
        assertEquals("low", map("complexity", List.of()).value());
        assertEquals("low", map("complexity", annotations(9)).value());
        assertEquals("medium", map("complexity", annotations(10)).value());
        assertEquals("medium", map("complexity", annotations(50)).value());
        assertEquals("high", map("complexity", annotations(51)).value());
    }

    @Test
    void pathReadsAFieldOfTheMatch() {
        assertEquals(new Output(TO, "3.5.3", null), map("result.version", List.of(framework("spring-boot", "3.5.3"))));
        assertEquals(new Output(TO, "pom.xml", null),
                map("result.location.file", List.of(framework("spring-boot", "3.5.3"))));
    }

    @Test
    void pathReadsAnEnumAsItsName() {
        Result maven = new Result("application-buildtool", "application",
                new BuildToolMatch(BuildToolMatch.Type.Maven, "3.9.4"));
        assertEquals(new Output(TO, "Maven", null), map("result.name", List.of(maven)));
    }

    @Test
    void pathWithoutMatchHasNoValueAndAWarning() {
        assertEquals(new Output(TO, null, "no match for result.version"), map("result.version", List.of()));
    }

    @Test
    void pathWithoutValueInTheMatchesHasNoValueAndAWarning() {
        // e.g. a Spring Boot version which cannot be resolved
        assertEquals(new Output(TO, null, "1 match(es) without a value for result.version"),
                map("result.version", List.of(framework("spring-boot", null))));
    }

    @Test
    void pathWithSeveralMatchesOfTheSameValue() {
        // e.g. a project with a pom.xml and a build.gradle declaring the same version
        assertEquals(new Output(TO, "3.5.3", null),
                map("result.version", List.of(framework("spring-boot", "3.5.3"), framework("spring-boot", "3.5.3"))));
    }

    @Test
    void pathWithDifferentValuesHasNoValueAndAWarning() {
        // Never take the first one silently (#485): the query must filter, e.g. is 'spring-boot'
        assertEquals(new Output(TO, null, "2 matches with different values for result.version: [3.5.3, 6.2.8]. "
                + "Filter the query to keep one match"),
                map("result.version", List.of(framework("spring-boot", "3.5.3"), framework("spring", "6.2.8"))));
    }

    @Test
    void pathToAFieldWhichDoesNotExistHasNoValueAndAWarning() {
        assertEquals(new Output(TO, null, "the match framework has no field result.versoin"),
                map("result.versoin", List.of(framework("spring-boot", "3.5.3"))));
    }
}
