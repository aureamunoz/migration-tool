---
name: analyze-application-to-file
description: "Use when user says: analyze the code, analyze the application, analyze the application under the path"
---

## Prerequisite

- If the `quarkit_analyze` mcp **tool is not available**, stop and tell the user "Quarkit MCP not available.
  Make sure the server is running."
- Logging is **disabled** by default. Only when the user asks for it (e.g. `log: true` in the prompt), read
  [log-tools.md](../log-tools.md) and follow it.

## Instructions

- Analyze the application using the `quarkit_analyze` tool **without** `return_json=true`, then report the results:
  - **Don't list** the project directory to be analyzed !
- The MCP tool will take care to save the reports according to different formats: JSON, YAML or Markdown:
  - **don't write** the report and don't create any file.

### Parameters

- **project_path** (required): Path of the application to analyze, as given by the user
- **output_path**: Path of the files where the MCP tool saves the reports. Use the path given by the
  user, otherwise don't pass it: the server then uses `<project_path>/quarkit-analyze.json`
- **report_type**: Type of the report saved by the MCP server, as given by the user (e.g. `report_type: md` in the
  prompt): a single type. The JSON file `output_path` is always saved; the other report is saved next to it:
  - `json` (when not given): only the JSON file, e.g. `/path/to/quarkit-analyze.json`
  - `markdown` (or `md`): also the Markdown report, e.g. `/path/to/quarkit-analyze.md`
  - `yaml` (or `yml`): also the YAML report, e.g. `/path/to/quarkit-analyze.yml`
  - `migration-spec`: also `migration-spec.yaml`, e.g. `/path/to/migration-spec.yaml`, with the values computed by
    the plan (e.g. `spring-quarkus-planning.yml`). When this file exists, the server only changes these values
- **query**: the path of the plan file given by the user (e.g. `plan: /path/to/java-app-v2.yml` in the prompt), or
  the name of a plan packaged with the server (e.g. `plan: spring-quarkus-planning.yml`), as is: the MCP server reads
  the queries of the plan (see [plans/java-app-v2.yml](../plans/java-app-v2.yml)). **Don't read** the plan file. When the user gives no plan, pass all the queries in a single argument, separated by `;`:
  ```
  java class all;java annotation all;java interface all;pom dependency all;properties all
  ```

Call the tool **once**:
```
quarkit_analyze(project_path="/path/to/app", output_path="/path/to/app/quarkit-analyze.json",
                report_type="markdown",
                query="/path/to/java-app-v2.yml")
```
Pass `report_type` only when the user gave it.

### Steps

1. Call `quarkit_analyze` with the [parameters](#parameters) above.
2. Read the fields of the text response, written as `<field>: <value>`:
   ```
   status: FOUND
   plan: Plan to analyze java code source
   precondition: find application.framework is 'spring-boot' AND find all java.class (matched)
   summary: Found 87 match(es) in project '/path/to/app' across 7 query(ies)
   projectPath: /path/to/app
   outputPath: /path/to/app/quarkit-analyze.json, /path/to/app/quarkit-analyze.md
   totalMatches: 87
   invalidQueries: 0
   matchesPerFileType: java=69, pom=10, properties=8
   ```
   - `status`: `FOUND` when at least one match was found, `NO_MATCHES` otherwise, `PRECONDITION_NOT_MET` when the
     project does not meet the precondition of the plan, `PRECONDITION_ERROR` when the precondition cannot be
     evaluated (e.g. a clause that no scanner supports)
   - `plan`, `precondition`: only with a plan
   - `summary`: one-line summary of the analysis
   - `outputPath`: absolute paths of all the files **already saved by the server**, separated by `, `: the JSON file
     first, then the report requested by `report_type` (`.md`, `.yml` or `migration-spec.yaml`)
3. Act on `status`:
   - `FOUND`: the server has already saved the reports. Do not run any command, do not call any other tool and do not
     read, check or print the report files. End with **only** these two lines:
     ```
     <summary field>
     Reports saved to: <outputPath field>
     ```
   - `NO_MATCHES`: Stop and tell the user that the analysis produced no results (the report files are saved anyway),
     and suggest checking that `project_path` points to the root of the application.
   - `PRECONDITION_NOT_MET`: the queries of the plan were not run (the report files are saved anyway). Stop and tell
     the user that the application does not meet the precondition of the plan, with the `summary` field.
   - `PRECONDITION_ERROR`: the precondition of the plan cannot be evaluated, so the queries were not run. This says
     nothing about the application: do not conclude that it does not meet the precondition. Stop and tell the user
     that the plan must be fixed, with the `summary` field.
   - The call fails (e.g. `Access denied`, plan file not found or invalid, a report file cannot be written): stop and report the error message to the
     user as is.
