---
name: analyze-application
description: "Use when user says: analyze the code, analyze the application, analyze the application under the path"
---

## Prerequisite

- If the `quarkit_analyze` mcp **tool is not available**, stop and tell the user "Quarkit MCP not available.
  Make sure the server is running."
- Logging is **disabled** by default. Only when the user asks for it (e.g. `log: true` in the prompt), read
  [log-tools.md](../log-tools.md) and follow it.

## Instructions

- Analyze the application using the `quarkit_analyze` tool, save the JSON report, then build the Markdown report
  with `jq`:
  - **Don't list** the project directory to be analyzed !

### Parameters

- **project_path** (required): Path of the application to analyze, as given by the user
- **output_path**: Path of the JSON file where you save the report. Use the path given by the user, otherwise
  `<project_path>/quarkit-analyze.json`
- **return_json**: always `true`: the MCP server then saves no file and returns the JSON analyze report to you
- **query**: All the queries in a single argument, separated by `;`:
  ```
  java class all;java annotation all;java interface all;pom dependency all;properties all
  ```

Call the tool **once** with all the queries:
```
quarkit_analyze(project_path="/path/to/app", output_path="/path/to/app/quarkit-analyze.json", return_json=true,
                query="java class all;java annotation all;java interface all;pom dependency all;properties all")
```

### Steps

1. Call `quarkit_analyze` with the [parameters](#parameters) above.
2. The text response **is** the JSON analyze report (nothing else).
   Read its fields:
   - `status`: `FOUND` when at least one match was found, `NO_MATCHES` otherwise
   - `summary`: one-line summary of the analysis
   - `outputPath`: path of the JSON file to write
3. Act on `status`:
   - `FOUND`:
     1. Write the whole JSON report, as is, to the file `outputPath` (create the parent folders if needed).
     2. Build the Markdown report `$R`, the path `outputPath` where `.json` is replaced by `.md`
        (e.g. `/path/to/quarkit-analyze.json` -> `/path/to/quarkit-analyze.md`), with **one** Bash call:
        ```shell
        jq -r -f ./mcp/skills/analyze/report.jq "<outputPath>" > "$R"
        ```
        `./mcp/skills/analyze/report.jq` is relative to the root of the project; if it does not exist, use the
        `report.jq` file of the parent folder of this `SKILL.md`. If `jq` is not installed, stop and tell the user to
        install it.
     3. Do not run any other command and do not read, check or print the JSON, `report.jq` or Markdown files. End
        with **only** these two lines:
        ```
        <summary field>
        Reports saved to: <outputPath>, <$R>
        ```
   - `NO_MATCHES`: do not write any file. Stop and tell the user that the analysis produced no results, and suggest
     checking that `project_path` points to the root of the application.
   - The call fails (e.g. `Access denied`): stop and report the error message to the user as is.
