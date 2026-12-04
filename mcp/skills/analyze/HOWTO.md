# How To guide

This guide explains how to set up the project able to use the `quarkit_analyze` mcp tool. By default, the tool saves
the reports itself (scenario 2); with `return_json=true`, it saves no file and returns the JSON report to the agent,
which writes it (scenario 1).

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
export QUARKIT_ALLOWED_DIRS=/path/to/quarkit/applications
# fishell: set -x QUARKIT_ALLOWED_DIRS $HOME/code/quarkus/mtool/quarkit/applications
acp mcp serve -e QUARKIT_ALLOWED_DIRS=$QUARKIT_ALLOWED_DIRS quarkit-http
```

**Note**: Replace `/path/to/quarkit/` with the path where this project has been cloned !

**Note**: The MCP server only reads and writes within `QUARKIT_ALLOWED_DIRS`: the application to analyze (`project_path`)
and the reports (`output_path`) must both be under it. This guide writes the reports to
`/path/to/quarkit/applications/reports/` for this reason.

## AI scenario

There are 2 scenarios, depending on who writes the reports:

| Scenario | JSON report | Other reports (next to the JSON file) |
|----------|-------------|---------------------------------------|
| 1 | Written by the agent: the tool is called with `return_json=true` | Markdown report built by the agent with `jq` (`report.jq`, one Bash call) |
| 2 | Written by the MCP server (default) | Written by the MCP server, depending on `report_type` given in the prompt |

`report_type` (scenario 2 only) is passed to the `quarkit_analyze` tool:

| `report_type` | Files written by the MCP server |
|---------------|---------------------------------|
| `json` (default) | `quarkit-analyze.json` |
| `markdown` | `quarkit-analyze.json` and `quarkit-analyze.md` |
| `yaml` | `quarkit-analyze.json` and `quarkit-analyze.yml` |

The tool response lists these files in `outputPath`, e.g. `outputPath: /path/to/quarkit/applications/reports/quarkit-analyze.json, /path/to/quarkit/applications/reports/quarkit-analyze.md`.

In both scenarios, the agent only prints the summary and the path of the report.

### Scenario 1: Agent writes the JSON report produced by MCP

**Description**: The skill calls the `quarkit_analyze` mcp tool with the parameter: `return_json: true`: the tool analyzes a java application, saves no file and returns only the JSON report, as text. The agent saves the report to the `output_path` file, then builds the Markdown report with `jq`.

- Run the following command in a 2nd terminal and pass as additional parameter: `return_json: true`:

```shell
# TERMINAL 2
rm -f /path/to/quarkit/applications/reports/quarkit-analyze.*
acp run -a claude-acp \
  --backup no \
  --mcp-server quarkit-http \
  -s ./mcp/skills/analyze/scenario-1/SKILL.md \
  -p "Analyze the application with tools. Project_path is: /path/to/quarkit/applications/spring-boot-todo-app. output_path: /path/to/quarkit/applications/reports/quarkit-analyze.json. return_json: true"
```

### Scenario 2: MCP writes the JSON report

**Description**: The `quarkit_analyze` mcp tool (called without `return_json`) analyzes a java application and saves the JSON report itself to the `output_path` file (default: `<project_path>/quarkit-analyze.json`). It only returns the fields of the analysis as text (`status`, `summary`, `projectPath`, `outputPath`, `totalMatches`, `invalidQueries`, `matchesPerFileType`): `outputPath` lists the files it saved. The agent doesn't write the JSON report.

**Note**: The report files are written by the MCP server process, so `output_path` must be a path that this process can write to, **within the allowed directories** (`QUARKIT_ALLOWED_DIRS`): the server rejects an `output_path` outside of them (`Access denied`), as it does for `project_path`. This applies to both scenarios, also with `return_json=true`.

- JSON report only (`report_type: json`, the default):

```shell
# TERMINAL 2
acp run -a claude-acp \
  --backup no \
  --mcp-server quarkit-http \
  -s ./mcp/skills/analyze/scenario-2/SKILL.md \
  -p "Analyze the application with tools. Project_path is: /path/to/quarkit/applications/spring-boot-todo-app. output_path: /path/to/quarkit/applications/reports/quarkit-analyze.json"
```

- Markdown (or YAML) report also written by the MCP server: pass to the prompt message `... report_type: markdown`
  (or `... report_type: yaml`). The agent runs no command.

```shell
acp run -a claude-acp \
  --backup no \
  --mcp-server quarkit-http \
  -s ./mcp/skills/analyze/scenario-2/SKILL.md \
  -p "Analyze the application with tools. Project_path is: /path/to/quarkit/applications/spring-boot-todo-app. output_path: /path/to/quarkit/applications/reports/quarkit-analyze.json. report_type: markdown"
```

### Measure the time and tokens of the scenarios

The script `mcp/scripts/run-scenarios.sh` runs scenario 1 (Markdown report built with `jq`) and scenario 2
(`report_type: md` by default; `-t` to change it, e.g. `-t yml`. The tool writes one report type per call:
`-t json,md,yml` runs scenario 2 three times, one run per type) with
`claude-acp` and `bob`, and appends a row per run to the Markdown table `mcp-skill-analyze_report.md`: time measured,
and tokens consumed by the agent session. `claude-acp` saves the tokens per call (input, cache write, cache read,
output); `bob` only saves the cost of the task and the context tokens of its last call.

```shell
./mcp/scripts/run-scenarios.sh                      # all the agents and scenarios
./mcp/scripts/run-scenarios.sh -a bob -s 2          # one agent, one scenario
./mcp/scripts/run-scenarios.sh -s 2 -t yml          # scenario 2 with report_type: yml
./mcp/scripts/run-scenarios.sh -s 2 -t json,md,yml  # 3 runs of scenario 2: JSON only, JSON + Markdown, JSON + YAML
```

### To log the Agent's tools called

When the skill is executed a `log` file can be populated: `ai-analysis-log_DATE_HOUR.txt` including the `Tools` that the agent called if you add to the prompt: `... log: true`
