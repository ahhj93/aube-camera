#!/usr/bin/env python3
"""Summarize AI co-authors and changed lines recorded in Git commit trailers."""

from collections import defaultdict
import re
import subprocess
import sys


AI_MARKERS = re.compile(
    r"\b(codex|copilot|claude|anthropic|antigravity|gemini|chatgpt|openai|gpt|cursor|windsurf|devin|aider)\b",
    re.IGNORECASE,
)
COAUTHOR = re.compile(r"(?im)^Co-authored-by:\s*(.*?)\s*<([^>]+)>\s*$")


def git(*args: str) -> str:
    return subprocess.check_output(["git", *args], text=True, encoding="utf-8")


def main() -> int:
    revision = sys.argv[1] if len(sys.argv) > 1 else "--all"
    raw = git("log", revision, "--no-merges", "--format=%H%x00%B%x00")
    fields = raw.split("\x00")
    totals: dict[str, dict[str, int]] = defaultdict(
        lambda: {"commits": 0, "added": 0, "deleted": 0}
    )

    for index in range(0, len(fields) - 1, 2):
        commit = fields[index].strip()
        message = fields[index + 1]
        if not commit:
            continue

        ai_coauthors = {
            (name.strip(), email.strip().lower())
            for name, email in COAUTHOR.findall(message)
            if AI_MARKERS.search(name) or AI_MARKERS.search(email)
        }
        if not ai_coauthors:
            continue

        added = deleted = 0
        for line in git("show", "--format=", "--numstat", "--no-renames", commit).splitlines():
            columns = line.split("\t", 2)
            if len(columns) == 3 and columns[0].isdigit() and columns[1].isdigit():
                added += int(columns[0])
                deleted += int(columns[1])

        for name, email in ai_coauthors:
            entry = totals[name]
            entry["commits"] += 1
            entry["added"] += added
            entry["deleted"] += deleted

    print("| AI co-author | Commits | Lines added | Lines removed |")
    print("|---|---:|---:|---:|")
    for name, counts in sorted(totals.items(), key=lambda item: item[0].casefold()):
        print(
            f"| {name.replace('|', '\\|')} | {counts['commits']} | "
            f"{counts['added']} | {counts['deleted']} |"
        )
    if not totals:
        print("| No AI co-authors recorded | 0 | 0 | 0 |")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
