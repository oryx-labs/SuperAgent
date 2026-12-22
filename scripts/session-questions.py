#!/usr/bin/env python3
"""List the questions a person sent in a Claude Code session, one Markdown file per session.

    scripts/session-questions.py                 # newest session of this project
    scripts/session-questions.py <session.jsonl> # a specific session
    scripts/session-questions.py <session.jsonl> --out docs/questions/session-YYYY-MM-DD-to-YYYY-MM-DD.md

Reads the session transcript under ~/.claude/projects/<project>/, keeps only messages the person typed
(no tool results, background task notifications or IDE context), and writes them grouped by day in local time.
"""
import argparse
import datetime as dt
import glob
import json
import os
import re
import sys

# The transcript folder name is the project root with every non-alphanumeric character turned into "-".
PROJECT_DIR = os.path.expanduser(
    "~/.claude/projects/" + re.sub(r"[^A-Za-z0-9]", "-", os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))))

SKIP_PREFIXES = ("<task-notification>", "<system-reminder>", "<command-", "<local-command", "Caveat:", "[Request interrupted")
MAX_CHARS = 1500


def session_paths(project_dir):
    return sorted(glob.glob(os.path.join(project_dir, "*.jsonl")), key=os.path.getmtime)


def user_texts(path):
    out = []
    for line in open(path, encoding="utf-8"):
        try:
            o = json.loads(line)
        except ValueError:
            continue
        if o.get("type") != "user" or o.get("isMeta") or o.get("isCompactSummary"):
            continue
        content = o.get("message", {}).get("content")
        text = None
        if isinstance(content, str):
            text = content
        elif isinstance(content, list):
            parts = [c.get("text") for c in content if isinstance(c, dict) and c.get("type") == "text"]
            if parts:
                text = "\n".join(parts)
        if not text:
            continue
        text = text.strip()
        if text.startswith("<ide_"):
            # IDE context arrives in its own text blocks; what the person typed is what is left.
            text = re.sub(r"^\s*<[a-z_]+>.*?</[a-z_]+>\s*", "", text, flags=re.S).strip()
        if not text or text.startswith(SKIP_PREFIXES):
            continue
        ts = o.get("timestamp")
        if not ts:
            continue
        out.append((dt.datetime.fromisoformat(ts.replace("Z", "+00:00")).astimezone(), text))
    return out


def render(items, start, end):
    lines = ["# 本次会话中我提的问题", "",
             f"记录本会话（{start} ～ {end}）里用户发出的问题与指令，按日期排列。", "",
             f"共 {len(items)} 条，来自会话记录。", ""]
    day = None
    for at, text in items:
        if at.date() != day:
            day = at.date()
            lines += [f"## {day.isoformat()}", ""]
        body = text if len(text) <= MAX_CHARS else text[:MAX_CHARS].rstrip() + "\n  …（原文较长，此处省略）"
        body = body.replace("\n", "\n  ")
        lines.append(f"- **{at.strftime('%H:%M')}** {body}")
    lines.append("")
    return "\n".join(lines)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("session", nargs="?", help="session transcript (.jsonl); default: newest in this project")
    ap.add_argument("--out", help="output file; default: docs/questions/session-<first>-to-<last>.md")
    args = ap.parse_args()
    root = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
    path = args.session or session_paths(PROJECT_DIR)[-1]
    items = user_texts(path)
    if not items:
        sys.exit("no questions found in " + path)
    start, end = items[0][0].date(), items[-1][0].date()
    out = args.out or os.path.join(root, "docs", "questions", f"session-{start}-to-{end}.md")
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    open(out, "w", encoding="utf-8").write(render(items, start, end))
    print(f"{len(items)} questions -> {out}")


if __name__ == "__main__":
    main()
