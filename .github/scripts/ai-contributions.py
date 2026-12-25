#!/usr/bin/env python3
"""Summarize AI co-authors and changed lines recorded in Git commit trailers."""

from collections import defaultdict
import argparse
from pathlib import Path
import re
import subprocess


AI_MARKERS = re.compile(
    r"\b(codex|copilot|claude|anthropic|antigravity|gemini|chatgpt|openai|gpt|mistral|cursor|windsurf|devin|aider)\b",
    re.IGNORECASE,
)
COAUTHOR = re.compile(r"(?im)^Co-authored-by:\s*(.*?)\s*<([^>]+)>\s*$")


def git(*args: str) -> str:
    return subprocess.check_output(["git", *args], text=True, encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("revision", nargs="?", default="--all")
    parser.add_argument("--update-readme", action="store_true")
    args = parser.parse_args()

    raw = git("log", args.revision, "--no-merges", "--format=%H%x00%B%x00")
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

    rows = [
        "| AI co-author | Commits | Lines added | Lines removed |",
        "|---|---:|---:|---:|",
    ]
    for name, counts in sorted(totals.items(), key=lambda item: item[0].casefold()):
        safe_name = name.replace("|", "\\|").replace("\n", " ")
        rows.append(
            f"| {safe_name} | {counts['commits']:,} | "
            f"{counts['added']:,} | {counts['deleted']:,} |"
        )
    if not totals:
        rows.append("| No AI co-authors recorded | 0 | 0 | 0 |")

    table = "\n".join(rows)
    if args.update_readme:
        readme = Path("README.md")
        contents = readme.read_text(encoding="utf-8")
        start = "<!-- AI-CONTRIBUTIONS:START -->"
        end = "<!-- AI-CONTRIBUTIONS:END -->"
        if contents.count(start) != 1 or contents.count(end) != 1:
            raise SystemExit("README.md must contain exactly one AI contributions marker pair")
        before, remainder = contents.split(start, 1)
        _, after = remainder.split(end, 1)
        readme.write_text(f"{before}{start}\n{table}\n{end}{after}", encoding="utf-8")
    else:
        print(table)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
