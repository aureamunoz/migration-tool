---
name: analyze-application-with-code
description: "Use when user says: analyze the code, analyze the application, analyze the application under the path"
---

## Prerequisite

- This skill does not use MCP tools: it runs a JBang script which calls the Quarkit MCP server over HTTP
  (`QUARKIT_MCP_URL`, default `http://localhost:8080/mcp`). Don't look for a `quarkit_analyze` tool.
- Logging is **disabled** by default. Only when the user asks for it (e.g. `log: true` in the prompt), read
  [log-tools.md](../log-tools.md) and follow it.

## Instructions

- Analyze the application by running the JBang alias `analyze-app@snowdrop/quarkit` **once**, with Bash, from any
  directory (the script is fetched from the Quarkit catalog: it is **not** in the project of the user):
  - **Don't list** the project directory to be analyzed !
  - **Don't search** for the script `AnalyzeApp.java`, and don't read the script, the API or the plan: the usage below
    is all you need.
- The MCP server, called by the script, saves the reports according to the type: JSON, YAML or Markdown:
  - **don't write** the report and don't create any file.

### Parameters

- `--project` (required): Path of the application to analyze, as given by the user
- `--output`: Path of the JSON report saved by the server, as given by the user (`output_path`). Otherwise don't pass
  it: the server then uses `<project>/quarkit-analyze.json`
- `--type`: Type of the other report saved by the server, as given by the user (`report_type`): `json` (not given),
  `md` (or `markdown`), `yml` (or `yaml`)
- `--plan`: the path of the plan file given by the user (`plan: ...` in the prompt), as is. Without plan, don't pass
  it: the script then runs the default queries

```shell
jbang analyze-app@snowdrop/quarkit --project /path/to/app \
  --plan /path/to/java-app-v2.yml --output /path/to/app/quarkit-analyze.json --type md
```

### Steps

1. Run the script with the [parameters](#parameters) above.
2. Read its output, one `<field>: <value>` per line:
   ```
   status: FOUND
   precondition: find application.framework is 'spring-boot' AND find all java.class (matched)
   summary: Found 89 match(es) in project '/path/to/app' across 9 query(ies)
   outputPath: /path/to/app/quarkit-analyze.json, /path/to/app/quarkit-analyze.md
   ```
3. Act on `status`:
   - `FOUND`: the server has already saved the reports. Do not run any other command and do not read, check or print
     the report files. End with **only** these two lines:
     ```
     <summary field>
     Reports saved to: <outputPath field>
     ```
   - `NO_MATCHES`: Stop and tell the user that the analysis produced no results (the report files are saved anyway),
     and suggest checking that `--project` points to the root of the application.
   - `PRECONDITION_NOT_MET`: the queries of the plan were not run (the report files are saved anyway). Stop and tell
     the user that the application does not meet the precondition of the plan, with the `summary` field.
   - `PRECONDITION_ERROR`: the precondition of the plan cannot be evaluated, so the queries were not run. This says
     nothing about the application: do not conclude that it does not meet the precondition. Stop and tell the user
     that the plan must be fixed, with the `summary` field.
   - The script prints `error: <message>` (exit code 1), e.g. the server is not reachable, `Access denied`, invalid
     plan: stop and report the message to the user as is.

### Other questions

Only when the user asks for something that `AnalyzeApp.java` does not print (e.g. "which frameworks and versions?"),
read [code/README.md](https://github.com/snowdrop/quarkit/blob/main/mcp/skills/analyze/code/README.md) and write a
short JBang script using the API: it prints only the values needed, never the whole report.
