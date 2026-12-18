# Quarkit code API

The tools of the Quarkit MCP server as Java methods, called from [JBang](https://www.jbang.dev) scripts: the agent
runs a script, the script calls the MCP server over HTTP and prints only what the agent needs. The intermediate
results (reports, matches, references) stay in the script.

The server: `QUARKIT_MCP_URL` (default `http://localhost:8080/mcp`). It must be running, and the paths given to the
tools must be under its `QUARKIT_ALLOWED_DIRS`.

## Ready-made scripts (`scripts/`)

The scripts are exposed as aliases of the [`jbang-catalog.json`](../../../../jbang-catalog.json) at the root of the
project, so that they run from **any directory** (e.g. the project of the user, which doesn't contain them):

| Command | What it prints |
|---------|----------------|
| `jbang analyze-app@snowdrop/quarkit --project <path> [--plan <plan.yml>] [--output <report.json>] [--type json\|md\|yml]` | `status`, `precondition`, `summary`, `outputPath` of the analysis; the server saves the reports (script `scripts/AnalyzeApp.java`) |
| `jbang list-tools@snowdrop/quarkit` | the tools of the server and their parameters (discovery, script `scripts/ListTools.java`) |

Inside a clone of the Quarkit project, the scripts can also be run directly: `jbang mcp/skills/analyze/code/scripts/AnalyzeApp.java ...`.

## API (`api/`)

`Quarkit quarkit = Quarkit.fromEnv();` then:

| Method | Tool | Returns |
|--------|------|---------|
| `analyze(projectPath, query, outputPath, reportType)` | `quarkit_analyze` | `Analysis`: `status()`, `summary()`, `outputPaths()`, `field(name)`, `report()` (the JSON report saved by the server, as a Jackson `JsonNode`) |
| `referencesList()` | `quarkit_references_list` | the reference maps and their sections (text) |
| `referenceLookup(map, section, key, mode)` | `quarkit_reference_lookup` | the Quarkus equivalent of a Spring annotation, property or dependency (text) |
| `validate(target, source, validator, skipCompile, parser)` | `quarkit_validate` | the validation result of a migrated project (text) |

`query` is either queries separated by `;`, each written `<fileType> <symbol> <operation>` (e.g.
`java class all;application framework.version all;application java.version all`), or the path of a plan file whose
queries use the `find ...` form (e.g. [plans/java-app-v2.yml](../plans/java-app-v2.yml)).

`null` means "default of the tool". A tool error (e.g. `Access denied`) throws `Quarkit.ToolException` with the message
of the server; a call error (server not reachable) throws `McpClient.McpException`.

## Write your own script

For a question the ready-made scripts do not answer, write a JBang script in a temporary directory that uses the API
with `//SOURCES` (URLs of the API: it is not in the project of the user), and print only the values needed:

```java
///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 21+
//SOURCES https://raw.githubusercontent.com/snowdrop/quarkit/main/mcp/skills/analyze/code/api/McpClient.java
//SOURCES https://raw.githubusercontent.com/snowdrop/quarkit/main/mcp/skills/analyze/code/api/Quarkit.java

import com.fasterxml.jackson.databind.JsonNode;

public class Frameworks {
    public static void main(String[] args) {
        Quarkit.Analysis analysis = Quarkit.fromEnv().analyze(args[0], "application framework.version all", null, null);
        // The report stays in the script: print only the frameworks
        for (JsonNode query : analysis.report().path("queries")) {
            for (JsonNode match : query.path("matches")) {
                System.out.println(match.path("result").asText().split(" \\| ")[0]);   // e.g. spring-boot:3.5.3
            }
        }
    }
}
```

Run it with `jbang /tmp/Frameworks.java /path/to/app`.
