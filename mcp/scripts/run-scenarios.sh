#!/usr/bin/env bash
# User command (never started by a skill): runs the analyze skill scenarios with the ACP agents and appends, for each run, a row to a Markdown table:
# time measured and tokens consumed by the agent session.
#   - scenario 1: the MCP server runs the queries of the plan PLAN_PATH, writes the JSON report and, depending on
#     report_type, the Markdown or YAML report
#   - scenario 1bis: same as scenario 1, but the agent has no MCP tool: it runs a JBang script which calls the MCP
#     server over HTTP (QUARKIT_MCP_URL, default http://localhost:8080/mcp)
#   - scenario 2: the agent writes the JSON report, then builds the Markdown report with jq
#
# Usage (from anywhere):
#   ./mcp/scripts/run-scenarios.sh                      # all the agents and scenarios
#   ./mcp/scripts/run-scenarios.sh -a bob -s 1          # one agent, one scenario
#   ./mcp/scripts/run-scenarios.sh -s 1 -s 1bis         # scenario 1: MCP tool call vs JBang script
#   ./mcp/scripts/run-scenarios.sh -s 1 -t yml          # report_type of scenario 1: json (default), md or yml
#   ./mcp/scripts/run-scenarios.sh -s 1 -t json,md,yml  # one run of scenario 1 per type (same as -t json -t md -t yml)
#   ./mcp/scripts/run-scenarios.sh -o results.md        # another results file
#
# Prerequisite: the quarkit-http MCP server is running (acp mcp serve -e QUARKIT_ALLOWED_DIRS=... quarkit-http)
#
# Environment variables (optional):
#   PROJECT_PATH  application to analyze (default: <repo>/applications/spring-boot-todo-app)
#   OUTPUT_PATH   JSON analyze report (default: <repo>/applications/reports/quarkit-analyze.json). It must be within
#                 the QUARKIT_ALLOWED_DIRS of the MCP server, like PROJECT_PATH, otherwise the server rejects it
#   PLAN_PATH     plan of scenario 1 (default: <repo>/mcp/skills/analyze/plans/java-app-v2.yml). It must also be
#                 within the QUARKIT_ALLOWED_DIRS of the MCP server
#   QUARKIT_MCP_URL  MCP server called by the JBang script of scenario 1bis (default: http://localhost:8080/mcp)

# Compatible with the bash 3.2 of macOS: no mapfile, no ${var,,}
set -u

usage() {
    sed -n '2,26p' "$0" | sed 's/^# \{0,1\}//'
}

# Options: -a/--agent, -s/--scenario and -t/--type can be repeated
AGENT_FLAGS=()
SCENARIO_FLAGS=()
TYPE_FLAGS=()
OUTPUT_FLAG=""
while [ $# -gt 0 ]; do
    case "$1" in
        -h | --help) usage; exit 0 ;;
        -a | --agent) [ $# -ge 2 ] || { echo "run-scenarios: $1: option requires an argument" >&2; exit 1; }
            AGENT_FLAGS+=("$2"); shift 2 ;;
        -s | --scenario) [ $# -ge 2 ] || { echo "run-scenarios: $1: option requires an argument" >&2; exit 1; }
            SCENARIO_FLAGS+=("$2"); shift 2 ;;
        -t | --type) [ $# -ge 2 ] || { echo "run-scenarios: $1: option requires an argument" >&2; exit 1; }
            TYPE_FLAGS+=("$2"); shift 2 ;;
        -o | --output) [ $# -ge 2 ] || { echo "run-scenarios: $1: option requires an argument" >&2; exit 1; }
            OUTPUT_FLAG="$2"; shift 2 ;;
        *) echo "run-scenarios: unknown option: $1" >&2; exit 1 ;;
    esac
done

# The skill paths are relative to the root of the git project
REPO_DIR="$(cd "$(dirname "$0")/../.." && pwd)" || exit 1
cd "$REPO_DIR" || exit 1

PROJECT_PATH="${PROJECT_PATH:-$REPO_DIR/applications/spring-boot-todo-app}"
OUTPUT_PATH="${OUTPUT_PATH:-$REPO_DIR/applications/reports/quarkit-analyze.json}"
PLAN_PATH="${PLAN_PATH:-$REPO_DIR/mcp/skills/analyze/plans/java-app-v2.yml}"
AGENTS=(claude-acp bob)
[ ${#AGENT_FLAGS[@]} -gt 0 ] && AGENTS=("${AGENT_FLAGS[@]}")
SCENARIOS=(1 1bis 2)
[ ${#SCENARIO_FLAGS[@]} -gt 0 ] && SCENARIOS=("${SCENARIO_FLAGS[@]}")
# The MCP tool writes one report type per call: one run of scenario 1 per type. The -t values can be repeated or
# separated by ',' or '+': -t json,md,yml = -t json -t md -t yml = 3 runs (JSON only, JSON + Markdown, JSON + YAML)
REPORT_TYPES=(json)
if [ ${#TYPE_FLAGS[@]} -gt 0 ]; then
    REPORT_TYPES=()
    for value in "${TYPE_FLAGS[@]}"; do
        IFS=',+ ' read -r -a parts <<< "$value"
        for type in "${parts[@]}"; do
            [ -n "$type" ] && REPORT_TYPES+=("$type")
        done
    done
fi
for type in "${REPORT_TYPES[@]}"; do
    case "$(printf '%s' "$type" | tr '[:upper:]' '[:lower:]')" in
        json | markdown | md | yaml | yml) ;;
        *) echo "Invalid report type: $type (use json, markdown, md, yaml or yml)" >&2; exit 1 ;;
    esac
done
REPORT_FILE="${OUTPUT_FLAG:-$REPO_DIR/mcp-skill-analyze_report.md}"
export CLAUDE_CODE_AUTO_MODE_SERVER=0

for cmd in acp jq sqlite3; do
    command -v "$cmd" >/dev/null 2>&1 || { echo "Missing command: $cmd" >&2; exit 1; }
done

# Prints, as Markdown table cells, the usage of the session of the agent ($1) started after $2 (epoch seconds):
# session | calls | input | cache write | cache read | output | total tokens | cost ($) | context tokens | tools
# A '-' means that the agent does not save this value
session_usage() {
    local agent="$1" start="$2" row id costs dir found
    case "$agent" in
        bob)
            # One row per task: costs = {"cost": <USD of the task>, "contextTokens": <tokens of the last call>}
            row="$(sqlite3 ~/.bob/db/bob.db "SELECT id || '|' || costs FROM tasks
                WHERE parent_id IS NULL AND created_at >= $start * 1000 ORDER BY created_at DESC LIMIT 1")"
            if [ -n "$row" ]; then
                id="${row%%|*}"
                costs="${row#*|}"
                printf '%s' "$costs" | jq -r --arg id "${id:0:8}" \
                    '"\($id) | - | - | - | - | - | - | \(.cost * 10000 | round / 10000) | \(.contextTokens) | -"'
                return
            fi
            ;;
        claude-acp)
            # Claude Code saves each session to ~/.claude/projects/<cwd with / and . replaced by ->/<session id>.jsonl
            dir="$HOME/.claude/projects/$(printf '%s' "$PWD" | sed 's#[/.]#-#g')"
            found="$(ls -t "$dir"/*.jsonl 2>/dev/null | while IFS= read -r f; do
                [ "$(stat -f %B "$f")" -ge "$start" ] || continue
                # Keep only the sessions started by the analyze prompt
                jq -e -s 'first(.[] | select(.type == "user")) | .message.content
                    | (if type == "string" then . else (map(.text? // "") | join(" ")) end)
                    | startswith("Analyze the application")' "$f" >/dev/null || continue
                # Tokens, cost and tools called: see claude-session-usage.jq
                session="$(basename "$f" .jsonl)"
                jq -r -s --arg id "${session:0:8}" -f "$REPO_DIR/mcp/scripts/claude-session-usage.jq" "$f"
                break
            done)"
            if [ -n "$found" ]; then
                echo "$found"
                return
            fi
            ;;
    esac
    echo "not found | - | - | - | - | - | - | - | - | -"
}

# The header must be the first lines of the file, otherwise the table is not rendered: it is added at the top when
# missing (also when the file already has rows), or replaced when it has not the last column (Tools)
HEADER='| Date | Agent | Project | Scenario | Report | Time (s) | Session | Calls | Input | Cache write | Cache read | Output | Total tokens | Cost ($) | Context tokens | Tools |'
SEPARATOR='|------|-------|---------|---------:|--------|---------:|---------|------:|------:|------------:|-----------:|-------:|-------------:|---------:|---------------:|-------|'
if [ "$(head -1 "$REPORT_FILE" 2>/dev/null)" != "$HEADER" ]; then
    rows="$(grep -E '^\|.+' "$REPORT_FILE" 2>/dev/null | grep -v -E '^\| Date|^\|-+\|')"
    # The rows written before the Project column: '-' as project
    if ! head -1 "$REPORT_FILE" 2>/dev/null | grep -q '| Project |'; then
        rows="$(printf '%s\n' "$rows" | sed -E 's/^(\|[^|]*\|[^|]*\|)/\1 - |/')"
    fi
    {
        echo "$HEADER"
        echo "$SEPARATOR"
        # 'if' and not '[ -n ] &&': an empty file must not make the block fail (the header would stay in the .tmp file)
        if [ -n "$rows" ]; then
            printf '%s\n' "$rows"
        fi
    } > "$REPORT_FILE.tmp" && mv "$REPORT_FILE.tmp" "$REPORT_FILE"
fi

# The project analyzed, in the Project column
PROJECT="$(basename "$PROJECT_PATH")"
RUN_ROWS=()
for AGENT in "${AGENTS[@]}"; do
    for SCENARIO in "${SCENARIOS[@]}"; do
        # Scenario 2 always builds the Markdown report with jq (one run): the plan and report_type are only passed to
        # scenario 1
        reports=("${REPORT_TYPES[@]}")
        [ "$SCENARIO" = 2 ] && reports=(md)
        for report in "${reports[@]}"; do
            prompt="Analyze the application with tools. Project_path is: $PROJECT_PATH. output_path: $OUTPUT_PATH."
            [ "$SCENARIO" != 2 ] && prompt="$prompt plan: $PLAN_PATH. report_type: $report"
            # Scenario 1bis: no MCP server attached to the agent, the JBang script calls it over HTTP
            mcp_server=(--mcp-server quarkit-http)
            [ "$SCENARIO" = 1bis ] && mcp_server=()
            base="${OUTPUT_PATH%.json}"
            rm -f "$OUTPUT_PATH" "$base.md" "$base.yml"
            start="$(date +%s)"
            acp run -a "$AGENT" \
                --backup no \
                ${mcp_server[@]+"${mcp_server[@]}"} \
                -s "./mcp/skills/analyze/scenario-$SCENARIO/SKILL.md" \
                -p "$prompt"
            elapsed=$(( $(date +%s) - start ))
            row="| $(date -r "$start" '+%Y-%m-%d %H:%M:%S') | $AGENT | $PROJECT | $SCENARIO | $report | $elapsed | $(session_usage "$AGENT" "$start") |"
            echo "$row" >> "$REPORT_FILE"
            RUN_ROWS+=("$row")
        done
    done
done

# The differences between the scenarios, in % of the first scenario run (per agent and report type): time, total
# tokens, cost ($ or bob coins) and context tokens
DIFF_ROWS="$(printf '%s\n' ${RUN_ROWS[@]+"${RUN_ROWS[@]}"} | awk -f "$REPO_DIR/mcp/scripts/scenario-diff.awk")"
if [ -n "$DIFF_ROWS" ]; then
    printf '%s\n' "$DIFF_ROWS" >> "$REPORT_FILE"
fi

# The rows of this run and their differences, then the file which has all the runs
echo
printf '%s\n' "$HEADER" "$SEPARATOR" ${RUN_ROWS[@]+"${RUN_ROWS[@]}"}
if [ -n "$DIFF_ROWS" ]; then
    printf '%s\n' "$DIFF_ROWS"
fi
echo
echo "Results: $REPORT_FILE"
