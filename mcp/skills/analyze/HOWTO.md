# How To guide

This guide explains how to set up the project able to use the `quarkit_analyze` mcp tool. By default, the tool saves
the reports itself (scenario 1, using the plan [plans/java-app-v2.yml](plans/java-app-v2.yml)). In scenario 1bis, the
agent calls no MCP tool: it runs a JBang script which calls the MCP server over HTTP (MCP "code execution" pattern).
With `return_json=true`, the tool saves no file and returns the JSON report to the agent, which writes it (scenario 2).

## Instructions

- Open a terminal (aka `TERMINAL 1`) and execute the following commands at the root of the project cloned to build and install the Quarkit mcp server:

```shell
# Root of the git project
mvn clean package -pl mcp -DskipTests -Dmcp.transport=http
acp mcp add -f quarkit-http -t http http://localhost:8080/mcp -- \
  jbang --deps dev.snowdrop.mtool:references:2.0.4-SNAPSHOT mcp/target/mcp-2.0.4-SNAPSHOT-http.jar
```

Next, launch the mcp server
```shell
# TERMINAL 1
export QUARKIT_ALLOWED_DIRS=/path/to/quarkit/applications,/path/to/quarkit/mcp/skills/analyze/plans
# fishell: set -x QUARKIT_ALLOWED_DIRS $HOME/code/quarkus/mtool/quarkit/applications,$HOME/code/quarkus/mtool/quarkit/mcp/skills/analyze/plans
acp mcp serve -e QUARKIT_ALLOWED_DIRS=$QUARKIT_ALLOWED_DIRS quarkit-http
```

**Note**: Replace `/path/to/quarkit/` with the path where this project has been cloned !

**Note**: The MCP server only reads and writes within `QUARKIT_ALLOWED_DIRS` (directories separated by `,`): the
application to analyze (`project_path`), the reports (`output_path`) and the plan file (scenario 1) must all be under
it. This guide writes the reports to `/path/to/quarkit/applications/reports/` and allows the folder of the plans
`/path/to/quarkit/mcp/skills/analyze/plans` for this reason.

## AI scenario

There are 3 scenarios, depending on who calls the tool and who writes the reports:

| Scenario | Queries | JSON report | Other reports (next to the JSON file) |
|----------|---------|-------------|---------------------------------------|
| 1 | From the plan `java-app-v2.yml` given in the prompt (`plan: ...`) | Written by the MCP server (default) | Written by the MCP server, depending on `report_type` given in the prompt |
| 1bis | Same as scenario 1, but the agent has no MCP tool: it runs the JBang script `code/scripts/AnalyzeApp.java`, which calls the MCP server over HTTP | Written by the MCP server | Written by the MCP server, depending on `report_type` |
| 2 | Inline, in the skill | Written by the agent: the tool is called with `return_json=true` | Markdown report built by the agent with `jq` (`report.jq`, one Bash call) |

`report_type` (scenarios 1 and 1bis) is passed to the `quarkit_analyze` tool:

| `report_type` | Files written by the MCP server |
|---------------|---------------------------------|
| `json` (default) | `quarkit-analyze.json` |
| `markdown` | `quarkit-analyze.json` and `quarkit-analyze.md` |
| `yaml` | `quarkit-analyze.json` and `quarkit-analyze.yml` |
| `migration-spec` | `quarkit-analyze.json` and `migration-spec.yaml` (needs a plan with `mapTo`, e.g. `spring-quarkus-planning.yml`) |

The tool response lists these files in `outputPath`, e.g. `outputPath: /path/to/quarkit/applications/reports/quarkit-analyze.json, /path/to/quarkit/applications/reports/quarkit-analyze.md`.

In both scenarios, the agent only prints the summary and the path of the report.

### Scenario 1: MCP writes the reports using the plan java-app-v2.yml

**Description**: The `quarkit_analyze` mcp tool (called without `return_json`) analyzes a java application using the
queries of the plan [plans/java-app-v2.yml](plans/java-app-v2.yml), passed as `query`, and saves the JSON report itself
to the `output_path` file (default: `<project_path>/quarkit-analyze.json`). It only returns the fields of the analysis as
text (`status`, `plan`, `precondition`, `summary`, `projectPath`, `outputPath`, `totalMatches`, `invalidQueries`,
`matchesPerFileType`): `outputPath` lists the files it saved. The agent doesn't write the JSON report and doesn't read
the plan.

The plan runs its queries only when the application meets its precondition: Spring Boot AND at least one Java class
(`find application.framework is 'spring-boot' AND find all java.class`). Otherwise, the status is `PRECONDITION_NOT_MET`: no query
is run, but the report is saved. When the precondition cannot be evaluated (e.g. a typo in a clause, so no scanner
supports it), the status is `PRECONDITION_ERROR`: no query is run, and the `error` of the precondition gives the reason. Each query of the report has the `id` of the plan query and the scanner which ran it
(e.g. `frameworks` is run by the `maven` scanner and finds `spring-boot:3.5.3`).

Some queries of the plan filter by value, e.g. `spring-rest-controllers`
(`find java.annotation is 'org.springframework.web.bind.annotation.RestController'`) or `spring-data-imports`
(`find java.import is 'org.springframework.data.*'`): they only return the matching annotations or imports.
A FQN value also checks the imports of the file, and a `.*` value includes the subpackages.
See [Java queries with a value](../../../README.md#java-queries-with-a-value-tree-sitter).

The same scenario works with the plan [plans/spring-quarkus-planning.yml](plans/spring-quarkus-planning.yml).
It computes the facts of `migration-spec.yaml` used by the planning module of the migration skill.
Each query has a `mapTo`: the JSON report then has `outputs`, the field of `migration-spec.yaml` and its value, e.g. `"detected_features.spring_web": true`.
`warnings` tells why a field has no value.
See [Values of migration-spec.yaml](../../README.md#values-of-migration-specyaml-mapto).

This plan is packaged with the server: pass only its name, `plan: spring-quarkus-planning.yml`.
With `report_type: migration-spec`, the MCP server also writes these values to `migration-spec.yaml`, next to the JSON report.
When the file exists, only these fields change.
See [Write migration-spec.yaml](../../README.md#write-migration-specyaml).

```shell
# TERMINAL 2
acp run -a claude-acp \
  --backup no \
  --mcp-server quarkit-http \
  -s ./mcp/skills/analyze/scenario-1/SKILL.md \
  -p "Analyze the application with tools. Project_path is: /path/to/quarkit/applications/spring-boot-todo-app. output_path: /path/to/quarkit/applications/spring-boot-todo-app-quarkus/quarkit-analyze.json. plan: spring-quarkus-planning.yml. report_type: migration-spec"
```

**Note**: The report files are written by the MCP server process, so `output_path` must be a path that this process can write to, **within the allowed directories** (`QUARKIT_ALLOWED_DIRS`): the server rejects an `output_path` outside of them (`Access denied`), as it does for `project_path`. This applies to both scenarios, also with `return_json=true`.

- JSON report only (`report_type: json`, the default):

```shell
# TERMINAL 2
acp run -a claude-acp \
  --backup no \
  --mcp-server quarkit-http \
  -s ./mcp/skills/analyze/scenario-1/SKILL.md \
  -p "Analyze the application with tools. Project_path is: /path/to/quarkit/applications/spring-boot-todo-app. output_path: /path/to/quarkit/applications/reports/quarkit-analyze.json. plan: /path/to/quarkit/mcp/skills/analyze/plans/java-app-v2.yml"
```

- Markdown (or YAML) report also written by the MCP server: pass to the prompt message `... report_type: markdown`
  (or `... report_type: yaml`). The agent runs no command.

```shell
# TERMINAL 2
acp run -a claude-acp \
  --backup no \
  --mcp-server quarkit-http \
  -s ./mcp/skills/analyze/scenario-1/SKILL.md \
  -p "Analyze the application with tools. Project_path is: /path/to/quarkit/applications/spring-boot-todo-app. output_path: /path/to/quarkit/applications/reports/quarkit-analyze.json. plan: /path/to/quarkit/mcp/skills/analyze/plans/java-app-v2.yml. report_type: markdown"
```

### Scenario 1bis: the agent runs a JBang script which calls the MCP server (code execution)

**Description**: Same analysis and reports as scenario 1, but the agent is started **without** the MCP server
(`--mcp-server` is not passed): it has no `quarkit_analyze` tool. The skill tells it to run, with Bash, the JBang
script [code/scripts/AnalyzeApp.java](code/scripts/AnalyzeApp.java), which calls the tool over HTTP and prints only
`status`, `precondition`, `summary` and `outputPath`. This applies the pattern described in
[Code execution with MCP](https://www.anthropic.com/research/code-execution-with-mcp): the tools are presented as code
(the Java API [code/api](code/api), described in [code/README.md](code/README.md)), the agent reads them only when it
needs them, and the intermediate results stay in the script.

```
prompt ─▶ skill scenario-1bis ─▶ Bash: jbang AnalyzeApp.java ─▶ api/Quarkit.analyze() ─▶ api/McpClient
        ─▶ POST $QUARKIT_MCP_URL (tools/call quarkit_analyze) ─▶ the server saves the reports
        ◀─ the script prints 4 lines ◀─ the agent prints the summary and the paths
```

For a question the script does not answer, the agent writes its own JBang script with the API (see
[code/README.md](code/README.md)). `jbang list-tools@snowdrop/quarkit` lists the tools of the server and their
parameters, to check that the API matches them.

The skill runs in the project of the user, which doesn't contain the script: it calls it through the alias
`analyze-app` of the [jbang-catalog.json](../../../jbang-catalog.json) (`jbang analyze-app@snowdrop/quarkit ...`), which
works from any directory.

**Prerequisites**: [JBang](https://www.jbang.dev/download/) and Java 21+ on the machine of the agent, the MCP server
running in `TERMINAL 1` (`QUARKIT_MCP_URL`, default `http://localhost:8080/mcp`), and the agent allowed to run
`jbang` with its Bash tool.

```shell
# TERMINAL 2
acp run -a claude-acp \
  --backup no \
  -s ./mcp/skills/analyze/scenario-1bis/SKILL.md \
  -p "Analyze the application with tools. Project_path is: /path/to/quarkit/applications/spring-boot-todo-app. output_path: /path/to/quarkit/applications/reports/quarkit-analyze.json. plan: /path/to/quarkit/mcp/skills/analyze/plans/java-app-v2.yml. report_type: markdown"
```

The script can also be run without agent, from any directory (or from a clone with
`jbang mcp/skills/analyze/code/scripts/AnalyzeApp.java`):
```shell
jbang analyze-app@snowdrop/quarkit --project /path/to/quarkit/applications/spring-boot-todo-app \
  --plan /path/to/quarkit/mcp/skills/analyze/plans/java-app-v2.yml --type md
```

### Scenario 2: Agent writes the JSON report produced by MCP

**Description**: The skill calls the `quarkit_analyze` mcp tool with the parameter: `return_json: true`: the tool analyzes a java application, saves no file and returns only the JSON report, as text. The agent saves the report to the `output_path` file, then builds the Markdown report with `jq`.

- Run the following command in a 2nd terminal and pass as additional parameter: `return_json: true`:

```shell
# TERMINAL 2
rm -f /path/to/quarkit/applications/reports/quarkit-analyze.*
acp run -a claude-acp \
  --backup no \
  --mcp-server quarkit-http \
  -s ./mcp/skills/analyze/scenario-2/SKILL.md \
  -p "Analyze the application with tools. Project_path is: /path/to/quarkit/applications/spring-boot-todo-app. output_path: /path/to/quarkit/applications/reports/quarkit-analyze.json. return_json: true"
```

### Measure the time and tokens of the scenarios

The script `mcp/scripts/run-scenarios.sh` (or `run-scenarios.fish`) runs scenario 1, 1bis (plan `java-app-v2.yml`,
`report_type: json` by default, i.e. the JSON report only; `-t` to change it, e.g. `-t md` or `-t yml`. The tool writes one report type per call:
`-t json,md,yml` runs scenario 1 three times, one run per type) and scenario 2 (Markdown report built with `jq`) with
`claude-acp` and `bob`, and appends a row per run to the Markdown table `mcp-skill-analyze_report.md`: time measured,
and tokens consumed by the agent session. `claude-acp` saves the tokens per call (input, cache write, cache read,
output); `bob` only saves the cost of the task and the context tokens of its last call.

```shell
./mcp/scripts/run-scenarios.sh                      # all the agents and scenarios
./mcp/scripts/run-scenarios.sh -a bob -s 1          # one agent, one scenario
./mcp/scripts/run-scenarios.sh -s 1 -s 1bis         # MCP tool call vs JBang script
./mcp/scripts/run-scenarios.sh -s 1 -t yml          # scenario 1 with report_type: yml
./mcp/scripts/run-scenarios.sh -s 1 -t json,md,yml  # 3 runs of scenario 1: JSON only, JSON + Markdown, JSON + YAML
PLAN_PATH=/path/to/plan.yml ./mcp/scripts/run-scenarios.sh -s 1  # scenario 1 with another plan
```

### To log the Agent's tools called

When the skill is executed a `log` file can be populated: `ai-analysis-log_DATE_HOUR.txt` including the `Tools` that the agent called if you add to the prompt: `... log: true`
