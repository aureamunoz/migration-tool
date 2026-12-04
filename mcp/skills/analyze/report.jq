# Builds the quarkit analyze report from the JSON analyze report file, in the order of the "Report content"
# section of the analyze skills (mcp/skills/analyze/scenario-*/SKILL.md).
# Usage: jq -r -f mcp/skills/analyze/report.jq /path/to/quarkit-analyze.json
def section($title; $lines): "\n## \($title)", (if ($lines | length) == 0 then "none" else $lines[] end);
def matches($q): [.queries[] | select(.query == $q) | .matches[].result];
def text: capture("text: (?<v>.*)$").v;
"## Summary", .summary,
section("Matches per query"; [.queries[] | "- \(.query): \(.count)"]),
section("Matches per file type"; [.matchesPerFileType | to_entries[] | "- \(.key): \(.value)"]),
section("Queries without matches or with an error";
  [.queries[] | select(.count == 0 or .error != null) | "- \(.query): \(.error // "no matches")"]),
section("Java files parsed"; [.queries[] | select(.query | startswith("java ")) | .matches[].result
  | if type == "object" then .filePath else capture("^Path: (?<p>[^,]+)").p end] | unique | map("- \(.)")),
section("Java classes and interfaces";
  (matches("java class all") | map("- \(text) (class)")) + (matches("java interface all") | map("- \(text) (interface)"))),
section("Annotations"; matches("java annotation all") | map(.name) | group_by(.) | map("- @\(.[0]): \(length)")),
section("Maven dependencies"; matches("pom dependency all") | map("- \(split(" | ")[1])")),
section("Properties"; matches("properties all") | map("- \(text)")),
section("JSON file"; [.outputPath])
