# Quarkus MCP Server and tools

Quarkus MCP server exposing the following MCP Tools using stdio or HTTP mode.

| Tool | Description | Section |
|---|---|---|
| `quarkit_analyze` | Analyzes a project to discover its Java classes, annotations, POM dependencies and properties | [Analyze Tool](#analyze-tool) |
| `quarkit_validate` | Validates that a Spring to Quarkus migration is correct and complete | [Validate tool](#validate-tool) |
| `quarkit_references_list` | Lists the available Spring to Quarkus reference maps and their sections | [References tool](#references-tool) |
| `quarkit_reference_lookup` | Looks up how a Spring annotation, configuration property or dependency maps to Quarkus | [References tool](#references-tool) |

## Compile the MCP server

The MCP transport extensions packaged within the uber-jar are selected using the property `mcp.transport`, which activates one of the following Maven profiles:

| Profile | Command | Transports | Uber-jar | Usage |
|---|---|---|---|---|
| `all` (default) | `mvn clean install` | `stdio` + `http` | `mcp/target/mcp-<version>-runner.jar` | Local development: `mvn quarkus:dev -pl mcp` |
| `stdio` | `mvn clean install -Dmcp.transport=stdio` | `stdio` | `mcp/target/mcp-<version>-stdio.jar` | Released |
| `http` | `mvn clean install -Dmcp.transport=http` | `http` | `mcp/target/mcp-<version>-http.jar` | Released |

**Note**: The default `-runner.jar` also starts an HTTP server on port `8080` when launched in `stdio` mode by an MCP client. Build the `stdio` uber-jar (`-Dmcp.transport=stdio`) to only use the stdio transport.

The two uber-jars are released on Maven Central under the GAV `dev.snowdrop.mtool:mcp:<version>` with the classifiers `stdio` and `http`.

To run the IT tests of the Quarkus MCP server (compiled as described above):
```shell
mvn clean verify -Pit -pl mcp
```

## Start the MCP server

Using `java -jar`:
```shell
# stdio transport (compiled with -Dmcp.transport=stdio)
java -jar ./mcp/target/mcp-2.0.2-SNAPSHOT-stdio.jar

# HTTP transport (compiled with -Dmcp.transport=http)
java -jar ./mcp/target/mcp-2.0.2-SNAPSHOT-http.jar
```

Or using `jbang` and the [`jbang-catalog.json`](../jbang-catalog.json) of the project (aliases: `mcp` for `stdio` and `mcp-http` for HTTP):
```shell
# stdio transport
jbang app install mcp@quarkit
jbang mcp@quarkit

# HTTP transport
jbang app install mcp-http@quarkit
jbang mcp-http@quarkit
```

Using the HTTP transport, the endpoint is then available at `http://localhost:8080/mcp`.

## Query the MCP server

### Option 1: curl

**Note**: Requires the MCP server started with the HTTP transport (see [Start the MCP server](#start-the-mcp-server)).

The server is stateless: each request must include the `MCP-Protocol-Version`, `Mcp-Method` (and `Mcp-Name` for `tools/call`) headers and the `_meta` object.

List all the tools:
```shell
curl -s http://localhost:8080/mcp \
        -H 'Content-Type: application/json' \
        -H 'Accept: application/json, text/event-stream' \
        -H 'MCP-Protocol-Version: 2026-07-28' \
        -H 'Mcp-Method: tools/list' \
        -d '{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientInfo":{"name":"curl","version":"1.0"},"io.modelcontextprotocol/clientCapabilities":{}}}}' | jq -r .
```

Analyze a project:
```shell
curl -s http://localhost:8080/mcp \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -H 'MCP-Protocol-Version: 2026-07-28' \
  -H 'Mcp-Method: tools/call' \
  -H 'Mcp-Name: quarkit_analyze' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"quarkit_analyze","arguments":{"query":"java class all;java annotation all","project_path":"./applications/spring-boot-todo-app"},"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientInfo":{"name":"curl","version":"1.0"},"io.modelcontextprotocol/clientCapabilities":{}}}}'
```

### Option 2: ACP client

The [ACP client](https://github.com/smallrye/smallrye-acp-client) is a Java client for the [Agent Client Protocol (ACP)](https://agentclientprotocol.com/get-started/introduction). It lets you talk to different LLMs through an `ACP` agent. With it, you can:

- send prompt messages to the agent (`-p`),
- provide skills to guide the agent (`-s`),
- declare how the agent reaches the Quarkus MCP server, either over HTTP or by launching it in `stdio` mode (`--mcp-server-config`).

Before using the `acp` client, install it and then install an `ACP` agent using the following commands:
```shell
# Latest version defined in the catalog
jbang app install acp@smallrye/smallrye-acp-client

# To get the list of the ACP Agents ...
acp registry list -r 
ACP Registry v1.0.0 - 41 agents available
Current platform: darwin-aarch64

ID                        VERSION      DISTRIBUTION   DESCRIPTION
------------------------------------------------------------------------------------------
agoragentic-acp           1.3.0        npx            Agent marketplace with 174+ AI capa...
amp-acp                   0.9.0        binary         ACP wrapper for Amp - the frontier ...
antigravity-acp           1.3.0        binary         Google’s AI coding agent
auggie                    0.36.0       npx            Augment Code's powerful software ag...
autohand                  0.2.1        npx            Autohand Code - AI coding agent pow...
..

# To install an agent
acp registry install claude-acp
```

You can then launch the ACP client and configure its parameters, such as `--mcp-server-config`, so that the agent can use the Quarkus MCP server during the conversation.

**Note**: You don't have to start the Quarkus MCP server separately. Instead, you can tell the ACP client how to launch it (using `java -jar` or JBang) with the `stdio` uber-jar, as shown in the examples of the [Tools](#tools) section.

## Tools

This section details the different `MCP Tool`, their parameters and how to interact with them using `acp run` command.

**Note**: The list of the commands is not exhaustive and can be expanded ;-)

### Analyze Tool

Tool name: `quarkit_analyze`

Analyze the source to discover the java classes, annotations, properties, etc files. Accepts multiple queries separated by semicolons, e.g. `java class all;java annotation all`.

| Parameter | Required | Default | Description |
|---|---|---|---|
| `query` | yes | | Queries to perform, separated by `;`. Each query has 3 parts: `<fileType> <symbol> <operation>`. Example: `java class all;java annotation all;pom dependency all;properties all`. Or the path of a [plan file](#plan-file) (`.yaml`, `.yml` or `.json`), or the name of a plan packaged with the server, e.g. `spring-quarkus-planning.yml`. A Java query of a plan can also filter by value, e.g. `find java.annotation is 'jakarta.persistence.Entity'` or `find java.import is 'org.springframework.kafka.*'`: see [Java queries with a value](../README.md#java-queries-with-a-value-tree-sitter). |
| `project_path` | no | `.` | Project path |
| `output_path` | no | `<project_path>/quarkit-analyze.json` | Path of the JSON report, saved by the server |
| `report_type` | no | `json` | Other report saved next to the JSON report: `markdown` (or `md`), `yaml` (or `yml`), or `migration-spec` (see [Write `migration-spec.yaml`](#write-migration-specyaml)). One type per call |
| `return_json` | no | `false` | `true` to return the JSON report to the agent: the server then saves no file |

The tool access is restricted to the allowed directories (see [Filesystem access guardrail](#filesystem-access-guardrail)).

```shell
# At the root of the GitHub repository
acp run \
  -a claude-acp \
  --backup no \
  --mcp-server-config '{"type":"stdio","name":"mtools","command":"java","args":["-jar", "./mcp/target/mcp-2.0.2-SNAPSHOT-stdio.jar"]}' \
  -p "The Project path of the code to analyze using the MCP tool: quarkit_analyze is: ./applications/spring-boot-todo-app"
```

#### Plan file

A plan file lists the queries to run, written with the [query language](../README.md#query-language).
Examples: [java-app-v2.yml](skills/analyze/plans/java-app-v2.yml) (inventory of a Java application) and [spring-quarkus-planning.yml](skills/analyze/plans/spring-quarkus-planning.yml) (facts of `migration-spec.yaml`).

```yaml
name: Plan to analyze java code source
scanner: treesitter                                          # optional: preferred scanner of the plan
precondition: find application.framework is 'spring-boot'    # optional: the queries run only when it matches
queries:
  - id: java-classes                                         # mandatory, kebab-case, unique in the plan
    query: find all java.class                               # mandatory
    description: Java classes of the application             # optional
    scanner: treesitter                                      # optional: the query is invalid when this scanner does not support it
```

Each query of the report has the `id` of its plan query.
The plan file must be under an allowed directory (see [Filesystem access guardrail](#filesystem-access-guardrail)).

The plans of [skills/analyze/plans](skills/analyze/plans) are also packaged with the server.
Give only their name, e.g. `query: spring-quarkus-planning.yml`: no path, and no allowed directory needed.

As for `application.properties`, the plan of the JAR is the default and a file of the plans directory overrides it.
The plans directory is the working directory of the server, or the directory of the property `quarkit.plans-dir` when it is set.
Only one directory is used: when `quarkit.plans-dir` is set, the working directory is not read.
To change a plan without building the server again, put your version in this directory:

```shell
java -Dquarkit.plans-dir=/path/to/my/plans -jar mcp-<version>-stdio.jar
# or
QUARKIT_PLANS_DIR=/path/to/my/plans jbang mcp@quarkit
```

For `query: spring-quarkus-planning.yml`, the server then reads:
1. `/path/to/my/plans/spring-quarkus-planning.yml` (or `./spring-quarkus-planning.yml` without `quarkit.plans-dir`), when this file exists.
2. Otherwise, the plan of the JAR.

A name which is in neither place is an error.
A path (with a `/`) is always read from the filesystem.

A plan of the working directory, and a path, must be under an allowed directory.
A directory set with `quarkit.plans-dir` does not need to be: it is set by whoever starts the server, as `quarkit.allowed-dirs`.

#### Values of `migration-spec.yaml` (`mapTo`)

The `migrate-spring-to-quarkus` skill uses `migration-spec.yaml` as the contract between its modules.
A plan query can compute the value of a field of this file from its matches, with `mapTo` ([#472](https://github.com/snowdrop/quarkit/issues/472)):

```yaml
queries:
  - id: spring-boot-version
    query: find application.framework.version is 'spring-boot'
    scanner: application
    mapTo:
      - from: result.version
        to: source_technology.spring_boot_version
  - id: spring-kafka
    query: find java.import is 'org.springframework.kafka.*'
    mapTo:
      - from: exists
        to: detected_features.spring_kafka
```

`to` is the path of the field in `migration-spec.yaml`, in snake_case, e.g. `detected_features.spring_kafka`.
Two queries cannot write the same field.

`from` tells how the value is computed from the matches of the query:

| `from` | Value | Example |
|---|---|---|
| `exists` | `true` when the query has at least one match, `false` otherwise | `spring_kafka: true` |
| `count` | the number of matches | `3` |
| `complexity` | `low` (fewer than 10 matches), `medium` (10 to 50) or `high` (more than 50) | `complexity: low` |
| `result.<field>` | a field of the match, e.g. `result.version`, `result.name` or `result.location.file` | `spring_boot_version: 3.5.3` |

With `result.<field>`, the query must return one value:
- When several matches give the same value, this value is used.
- When they give different values, the field has no value and the report has a warning.
  The first value is never taken silently: filter the query instead, e.g. `is 'spring-boot'` (`find application.framework.version` also returns `spring`).
- A field which the match does not have (e.g. a typo) gives no value and a warning.
- No match, or matches without this field (e.g. a version which cannot be resolved), gives no value and a warning.

The fields of the match depend on the query.
[Results of the queries](docs/query-results.md) lists, for each query, the scanner, the match and its fields.

The query itself does not change: it selects the matches, `mapTo` computes the value.

The JSON report then has two more fields:
```json
"outputs": {
  "source_technology.build_tool": "Maven",
  "source_technology.spring_boot_version": "3.5.3",
  "detected_features.spring_kafka": false,
  "metadata.complexity": "low"
},
"warnings": ["java-version: the match java-version has no field result.versoin"]
```
- `outputs` has the fields with a value, in the order of the plan.
- `warnings` tells why a field has no value, with the id of the query.
- A query in error gives no value and a warning: its error is in the report of the query.
- So every field of a `mapTo` without value has a warning.
- When the precondition is not met, or no query has a `mapTo`, the report has no `outputs`.

The plan [spring-quarkus-planning.yml](skills/analyze/plans/spring-quarkus-planning.yml) computes the facts used by the planning module of the skill: `source_technology`, `detected_features` (without `view_layer`) and `metadata.complexity`.

#### Write `migration-spec.yaml`

With `report_type: migration-spec`, the server writes the `outputs` to `migration-spec.yaml`, next to the JSON report ([#472](https://github.com/snowdrop/quarkit/issues/472)).
For example, `output_path: <target>/quarkit-analyze.json` gives `<target>/migration-spec.yaml`.

```json
{
  "query": "spring-quarkus-planning.yml",
  "project_path": "./applications/spring-boot-todo-app",
  "output_path": "./applications/spring-boot-todo-app-quarkus/quarkit-analyze.json",
  "report_type": "migration-spec"
}
```

The skill can write `migration-spec.yaml` before or after the tool:
- When the file does not exist, the server creates it with the fields of the `outputs` only.
- When the file exists, only the fields of the `outputs` change.
  The other fields (`project`, `target_technology`, `decisions`, `metadata.generatedAt`...) are kept.
- A field without value is not written: the existing value is kept, and `warnings` tells it.
- The server writes the whole file again: the values of the other fields are kept, but their comments are lost.

```yaml
source_technology:
  build_tool: Maven
  spring_boot_version: 3.5.3
  java_version: "21"
detected_features:
  spring_web: true
  spring_data_jpa: true
  spring_security: false
  spring_kafka: false
  spring_rabbitmq: false
  spring_jms: false
  spring_scheduled: false
  spring_cache: false
metadata:
  complexity: low
```

When the report has no value, the tool returns an error (`Nothing written to '<path>': <reason>`) and `migration-spec.yaml` does not change.
The error gives the reason: the precondition is not met, the precondition cannot be evaluated, no query has a `mapTo`, or no field has a value (with the `warnings`).
The JSON report is saved anyway.

Not written yet: `detected_features.view_layer` (needs a query on files).

### Validate tool

Tool name: `quarkit_validate`

Validate that a Spring to Quarkus migration is correct and complete. Runs validators against the migrated Quarkus project, comparing it with the original Spring project:

- `project-setup`: project structure, no Spring annotations or dependencies, Quarkus BOM and plugin, `mvn compile`
- `persistence`: missing entities, field mismatches, ID strategy changes, relationship differences, and compilation (Maven or Gradle)
- `rest`: HTTP endpoints of Spring MVC controllers and Jakarta REST resources, matched by verb and path: missing or extra endpoints, path, query, header and cookie params, request body, response type and media types. It reads the mappings inherited from interfaces, as generated by openapi-generator, and the sources in `target/generated-sources`
- `ui`: view layer migration for the given `uiMigrationType` (legacy view technology removed, Qute, FreeMarker or MyFaces setup, template locations, static resources, CSRF tokens, view parity, Quarkus build)

| Parameter | Required | Default | Description |
|---|---|---|---|
| `target` | yes | | Path to the migrated Quarkus project to validate |
| `source` | for `persistence`, `rest`, `ui` and `all` | | Path to the original Spring project |
| `validator` | no | `all` | Validator to run: `project-setup`, `persistence`, `rest`, `ui`, or `all` |
| `skipCompile` | no | `false` | Skip the build check |
| `parser` | no | `treesitter` | Java parser to use: `treesitter` (default) or `javaparser` |
| `uiMigrationType` | for `ui` | | UI migration type(s), comma-separated for projects mixing view technologies (e.g. `thymeleaf-qute,jsp-qute`). With `all`, the `ui` validator only runs when it is set |

UI migration types: `jsp-qute`, `thymeleaf-qute`, `freemarker-qute`, `freemarker-quarkus` (FreeMarker preserved with `quarkus-freemarker`), `jsf-qute`, `jsf-myfaces` (JSF preserved with MyFaces). A view technology is either migrated to Qute or preserved, so `freemarker-qute` cannot be combined with `freemarker-quarkus`, nor `jsf-qute` with `jsf-myfaces`.

The tool access is restricted to the allowed directories (see [Filesystem access guardrail](#filesystem-access-guardrail)) and the `validator` value is checked before execution.

```shell
acp run \
  -a claude-acp \
  --backup no \
  -s ./mcp/skills/validate/SKILLS.md \
  --mcp-server-config '{"type":"stdio","name":"mtools","command":"java","args":["-jar", "./mcp/target/mcp-2.0.2-SNAPSHOT-stdio.jar"]}' \
  -p "Validate the migration of the spring project: ./applications/spring-jpa-crud against the quarkus project: ./applications/spring-jpa-crud-quarkus. Only run the validator: persistence"
```

To validate the view layer, run the `ui` validator with the UI migration type. For example, for the Thymeleaf application `./applications/spring-boot-todo-app` migrated to `<quarkus-project>`:

```shell
-p "Validate the migration of the spring project: ./applications/spring-boot-todo-app against the quarkus project: <quarkus-project>. Only run the validator: ui, with the UI migration type: thymeleaf-qute"
```

### References tool

#### `quarkit_references_list`

List the available Spring to Quarkus reference maps (`annotation`, `config`, `dependency`) with their sections and number of records.

This tool has no parameter but user can override using the property `quarkit.references.path` the path to point to a directory, or to a jar/zip, containing the JSON files. In a jar, at the root or under `references/`. A file found there takes precedence over the one available on the classpath; a missing file falls back to the classpath.

```shell
// Point to the references jar
jbang -Dquarkit.references.path=./references/target/references-2.0.2-SNAPSHOT.jar mcp@quarkit

// Define the jar as jbang dependency
jbang --deps dev.snowdrop.mtool:references:2.0.2-SNAPSHOT mcp@quarkit

// Or point to a plain directory containing the JSON files
jbang -Dquarkit.references.path=/path/to/references-dir mcp@quarkit
```

#### `quarkit_reference_lookup`

Look up how a Spring annotation, configuration property or dependency is migrated to Quarkus. Returns the matching rows as JSON: `section`, `spring`, `quarkus`, `compat` (`SUPPORTED`, `NOT_SUPPORTED` or `SUPPORTED_WITH_CHANGE` with the Quarkus Spring compatibility extensions) and `notes`.

At least one of `section` or `key` must be provided:
- `map` + `section`: returns the list of all the rows of the section
- `map` + `key`: returns the rows matching the key in the whole map
- `map` + `section` + `key`: returns the rows matching the key within the section

| Parameter | Required | Default | Description |
|---|---|---|---|
| `map` | yes | | Reference map to search: `annotation`, `config` or `dependency` |
| `section` | no | | Section of the map (see `quarkit_references_list`), e.g. `Dependency Injection`. Exact match (case-insensitive) is preferred, otherwise a substring match is used |
| `key` | no | | Spring annotation, property or dependency to look for, e.g. `@Primary`. Exact match (case-insensitive) is preferred, otherwise a substring match is used. Restricted to `section` when provided |
| `mode` | no | `full` | `full` returns all fields, `compat` returns only `spring`, `quarkus` and `compat` |

An error JSON (`{"error": "..."}`) is returned when the `map` is unknown, when neither `section` nor `key` is provided, or when the `mode` is not `full` or `compat`.

Example of tool arguments:

```json
{ "map": "annotation", "section": "Dependency Injection", "key": "@Primary", "mode": "compat" }
```

See [`cmds.md`](cmds.md) for ready-to-use HTTPie queries.

#### Resources

The reference JSON data are also available as MCP resources: 
- `mtool://references/annotation-map`, 
- `mtool://references/config-map`, 
- `mtool://references/dependency-map` 
and the resource template `mtool://references/{map}/{key}`, where `{key}` is either a Spring key or the name of a section (which returns all its rows).

## Filesystem access guardrail

The MCP server restricts `tool access` to a set of allowed directories, following the [MCP local server security](https://modelcontextprotocol.io/docs/2026-07-28/tutorials/security/local-server-security#limit-filesystem-access) convention. The `quarkit_analyze` and `quarkit_validate` tools will reject any path outside these boundaries.

By default, when we start the MCP server, the current working directory (`.`) will be set as `auhtorized` path to access files when running the tools.
To override, pass the following system property `-Dquarkit.allowed-dirs=<dir1>,<dir2>` or the environment variable `QUARKIT_ALLOWED_DIRS=<dir1>,<dir2>` to expand access (the same applies to `quarkit.references.path` / `QUARKIT_REFERENCES_PATH`)

```shell
// Restrict to only the applications directory
--mcp-server-config '{"type":"stdio","name":"mtools","command":"java","args":["-Dquarkit.allowed-dirs=./applications", "-jar", "./mcp/target/mcp-2.0.2-SNAPSHOT-stdio.jar"]}'

// Allow access to multiple directories
--mcp-server-config '{"type":"stdio","name":"mtools","command":"java","args":["-Dquarkit.allowed-dirs=./applications,/tmp/projects", "-jar", "./mcp/target/mcp-2.0.2-SNAPSHOT-stdio.jar"]}'

// HTTP server registered in the acp registry and launched with: acp mcp serve
acp mcp serve -e QUARKIT_ALLOWED_DIRS=./applications,/tmp/projects -e QUARKIT_REFERENCES_PATH=./references/target/references-2.0.2-SNAPSHOT.jar quarkit-http
```