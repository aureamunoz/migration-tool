# Log Tools executed

## Instructions

- Follow these instructions only when the user asked for logging (e.g. `log: true` in the prompt).
- Do not write the log while working: keep track of the actions, then write the log file **once, at the end of the
  session, with a single Write call**, using the template below.
- Name the file **ai-analysis-log_<timestamp>.txt**, with the timestamp of the end of the session
  (format `yyyyMMdd-HHmmss`). Do not run a `date` command for it: use the current date and time you know.
- Log one entry per **tool call** (not per reasoning step or thought). Every entry includes:
    - The action description
    - The tool executed
    - Why you decided to take this action, in one line
- Show the path of the log file at the end of the session

## Log Template

```txt
AI Analysis Log - <TIMESTAMP>
Project: <PATH>
MCP Tools: <ENABLED | DISABLED>
================================================================================

[ACTION 1] Call MCP tool: quarkit_analyze
  Tool: quarkit_analyze
  Arguments: project_path=<PATH>, output_path=<FILE>, query=<QUERIES>
  Why: Scan the application as requested
  Result: <summary field>
```

## Log Format — MCP Tool Calls

```txt
[ACTION N] Call MCP tool: <TOOL_NAME>
  Tool: <TOOL_NAME>
  Arguments: <ARGS>
  Why: <REASON>
  Result: <SUMMARY OF OUTPUT>
```

## Log Format — Fallback

```txt
[ACTION N] MCP tool <TOOL_NAME> failed: <ERROR>. Falling back to agent tools.
  Tool: Bash / Read
  Why: MCP call failed, performing equivalent work with agent tools
  Result: <SUMMARY OF OUTPUT>
```