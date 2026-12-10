# How To guide

This guide explains how to set up the project able to use the `quarkit_analyze` mcp tool. By default, the tool saves
the reports itself (scenario 1, using the plan [plans/java-app-v2.yml](plans/java-app-v2.yml)); with
`return_json=true`, it saves no file and returns the JSON report to the agent, which writes it (scenario 2).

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

There are 2 scenarios, depending on who writes the reports:

| Scenario | Queries | JSON report | Other reports (next to the JSON file) |
|----------|---------|-------------|---------------------------------------|
| 1 | From the plan `java-app-v2.yml` given in the prompt (`plan: ...`) | Written by the MCP server (default) | Written by the MCP server, depending on `report_type` given in the prompt |
| 2 | Inline, in the skill | Written by the agent: the tool is called with `return_json=true` | Markdown report built by the agent with `jq` (`report.jq`, one Bash call) |

`report_type` (scenario 1 only) is passed to the `quarkit_analyze` tool:

| `report_type` | Files written by the MCP server |
|---------------|---------------------------------|
| `json` (default) | `quarkit-analyze.json` |
| `markdown` | `quarkit-analyze.json` and `quarkit-analyze.md` |
| `yaml` | `quarkit-analyze.json` and `quarkit-analyze.yml` |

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
(`find application.framework is 'spring-boot' AND find all java.class`). Otherwise, the status is `PRECONDITION_FAILED`: no query
is run, but the report is saved. Each query of the report has the `id` of the plan query and the scanner which ran it
(e.g. `frameworks` is run by the `maven` scanner and finds `spring-boot:3.5.3`).

Some queries of the plan filter by value, e.g. `spring-rest-controllers`
(`find java.annotation is 'org.springframework.web.bind.annotation.RestController'`) or `spring-data-imports`
(`find java.import is 'org.springframework.data.*'`): they only return the matching annotations or imports.
A FQN value also checks the imports of the file, and a `.*` value includes the subpackages.
See [Java queries with a value](../../../README.md#java-queries-with-a-value-tree-sitter).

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

The script `mcp/scripts/run-scenarios.sh` (or `run-scenarios.fish`) runs scenario 1 (plan `java-app-v2.yml`,
`report_type: md` by default; `-t` to change it, e.g. `-t yml`. The tool writes one report type per call:
`-t json,md,yml` runs scenario 1 three times, one run per type) and scenario 2 (Markdown report built with `jq`) with
`claude-acp` and `bob`, and appends a row per run to the Markdown table `mcp-skill-analyze_report.md`: time measured,
and tokens consumed by the agent session. `claude-acp` saves the tokens per call (input, cache write, cache read,
output); `bob` only saves the cost of the task and the context tokens of its last call.

```shell
./mcp/scripts/run-scenarios.sh                      # all the agents and scenarios
./mcp/scripts/run-scenarios.sh -a bob -s 1          # one agent, one scenario
./mcp/scripts/run-scenarios.sh -s 1 -t yml          # scenario 1 with report_type: yml
./mcp/scripts/run-scenarios.sh -s 1 -t json,md,yml  # 3 runs of scenario 1: JSON only, JSON + Markdown, JSON + YAML
PLAN_PATH=/path/to/plan.yml ./mcp/scripts/run-scenarios.sh -s 1  # scenario 1 with another plan
```

### To log the Agent's tools called

When the skill is executed a `log` file can be populated: `ai-analysis-log_DATE_HOUR.txt` including the `Tools` that the agent called if you add to the prompt: `... log: true`
