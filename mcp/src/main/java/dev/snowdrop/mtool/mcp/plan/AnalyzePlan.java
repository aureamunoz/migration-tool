package dev.snowdrop.mtool.mcp.plan;

import java.util.List;

/**
 * Plan of the MCP tool {@code quarkit_analyze}: the queries to run on a project, read from a YAML (or JSON) file by
 * {@link PlanLoader}.
 *
 * <pre>
 * name: Plan to analyze a Spring Boot application
 * scanner: treesitter                       # optional: preferred scanner of the plan
 * precondition: find all java.class         # optional: the queries run only when it matches
 * queries:
 *   - id: java-classes                      # required, kebab-case, unique in the plan
 *     query: find all java.class            # required, written with the query language
 *   - id: spring-dependencies
 *     description: Dependencies of the project
 *     query: find all pom.dependency
 *     scanner: maven                        # optional: scanner of this query only
 * </pre>
 *
 * @param name name of the plan, copied to the report
 * @param scanner preferred scanner of the plan: used when it supports the query, otherwise another scanner supporting
 *        the query is used. Null for the default scanner of the tool
 * @param precondition query which must match for the queries to run, null when there is none
 * @param queries the queries to run, in this order
 */
public record AnalyzePlan(String name, String scanner, String precondition, List<PlanQuery> queries) {

    /**
     * A query of the plan.
     *
     * @param id identifier of the query, copied to the report to match the results with the query
     * @param query the query, written with the query language, e.g. {@code find all java.class}
     * @param description optional description, copied to the report
     * @param scanner scanner which must run the query, null to use the scanner of the plan. The query is invalid when
     *        this scanner does not support it: no other scanner is used
     */
    public record PlanQuery(String id, String query, String description, String scanner) {
    }
}
