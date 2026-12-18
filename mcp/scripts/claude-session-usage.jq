# Usage of a Claude Code session file (<session id>.jsonl, read with jq -s), as Markdown table cells:
#   session | calls | input | cache write | cache read | output | total tokens | cost ($) | context tokens | tools
# Used by run-scenarios.sh and run-scenarios.fish (jq -r -s --arg id <8 first chars of the session id> -f <this file>).
#
# An assistant message is saved once per content block: each message id is counted once. The cost uses the prices of
# the Claude API per million tokens (input, output, cache read); a cache write costs 1.25 x the input price (5 min)
# or 2 x (1 hour). Model unknown: the prices of claude-opus-5-5.
def price: {
    "claude-opus-5-5":   [4, 20, 0.2],
    "claude-opus-5":     [5, 25, 0.5],
    "claude-sonnet-5-5": [2, 10, 0.1],
    "claude-haiku-5-5":  [0.1, 0.5, 0.01],
    "claude-fable-5-2":  [8, 40, 0.2]
  }[.] // [4, 20, 0.2];

[.[] | select(.type == "assistant")] as $assistant
| ($assistant | map(select(.message.usage != null)) | unique_by(.message.id)) as $messages
| ($messages | map(.message.usage)) as $usage
| ($messages | map(
      (.message.model | price) as $p | .message.usage as $u | ($u.cache_creation // {}) as $cc
      | ($cc.ephemeral_5m_input_tokens // $u.cache_creation_input_tokens // 0) as $w5
      | ($cc.ephemeral_1h_input_tokens // 0) as $w1
      | ($u.input_tokens * $p[0] + $w5 * $p[0] * 1.25 + $w1 * $p[0] * 2
         + ($u.cache_read_input_tokens // 0) * $p[2] + $u.output_tokens * $p[1]) / 1000000)
    | add // 0) as $cost
# The tools called, in order, once each: mcp__<server>__<tool> -> <tool>, Bash -> Bash(<command>)
| ([$assistant[].message.content[]? | select(.type == "tool_use")]
   | reduce .[] as $t ([]; if any(.[]; .id == $t.id) then . else . + [$t] end)
   | map(if (.name | startswith("mcp__")) then (.name | split("__") | last)
         elif .name == "Bash" then "Bash(" + ((.input.command // "") | split(" ") | first | split("/") | last) + ")"
         else .name end)
   | join(", ")) as $tools
| {i: ($usage | map(.input_tokens) | add // 0), cw: ($usage | map(.cache_creation_input_tokens // 0) | add // 0),
   cr: ($usage | map(.cache_read_input_tokens // 0) | add // 0), o: ($usage | map(.output_tokens) | add // 0),
   n: ($usage | length)}
| "\($id) | \(.n) | \(.i) | \(.cw) | \(.cr) | \(.o) | \(.i + .cw + .cr + .o) | \($cost * 10000 | round / 10000) | - | \(if $tools == "" then "-" else $tools end)"
