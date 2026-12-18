# Reads the table rows of one run of run-scenarios.(sh|fish) and prints, for each agent, project and report type, one row per
# scenario compared with the first scenario run (the baseline): the difference in % of the time, total tokens,
# cost ($ for claude-acp, coins for bob) and context tokens. '-' when a value is missing or the baseline is 0.
#
#   printf '%s\n' "${RUN_ROWS[@]}" | awk -f mcp/scripts/scenario-diff.awk
#
# Columns: 1 Date | 2 Agent | 3 Project | 4 Scenario | 5 Report | 6 Time (s) | 7 Session | 8 Calls | 9 Input |
# 10 Cache write | 11 Cache read | 12 Output | 13 Total tokens | 14 Cost | 15 Context tokens | 16 Tools

function pct(v, b) {
    if (v !~ /^[0-9.]+$/ || b !~ /^[0-9.]+$/ || b + 0 == 0) return "-"
    return sprintf("%+.1f%%", (v - b) * 100 / b)
}

BEGIN { FS = "|" }

/^\|/ {
    n = split($0, raw, "|")
    for (i = 2; i < n; i++) { c[i - 1] = raw[i]; gsub(/^ +| +$/, "", c[i - 1]) }
    key = c[2] SUBSEP c[3] SUBSEP c[5]
    if (!(key in base)) {
        base[key] = 1
        for (i = 1; i <= 16; i++) b[key, i] = c[i]
        next
    }
    printf "| Δ %% | %s | %s | %s vs %s | %s | %s | - | - | - | - | - | - | %s | %s | %s | - |\n",
        c[2], c[3], c[4], b[key, 4], c[5], pct(c[6], b[key, 6]),
        pct(c[13], b[key, 13]), pct(c[14], b[key, 14]), pct(c[15], b[key, 15])
}
