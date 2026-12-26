#!/usr/bin/env python3
"""Changed-line coverage report built from each module's JaCoCo XML.

Report mode by default: prints a Markdown summary and exits 0. Pass --enforce to
exit non-zero when changed-line coverage or a key module falls under its threshold.
"""

import argparse
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

DEFAULT_THRESHOLD = 60.0
KEY_MODULE_THRESHOLDS = {
    "superagent-core": 70.0,
    "superagent-api": 70.0,
    "superagent-storage": 65.0,
    "superagent-task": 60.0,
    "superagent-agent": 60.0,
    "superagent-web": 60.0,
    "superagent-plugin-api": 70.0,
}
JACOCO_XML = Path("target/site/jacoco/jacoco.xml")


def git(root, *args):
    return subprocess.run(["git", *args], cwd=root, capture_output=True, text=True)


def repo_root():
    result = git(Path.cwd(), "rev-parse", "--show-toplevel")
    if result.returncode != 0:
        sys.exit(f"changed-coverage: not inside a git repository: {result.stderr.strip()}")
    return Path(result.stdout.strip())


def diff_base(root, base):
    """Resolve the commit to diff against: merge-base of base and HEAD, else base itself."""
    merge_base = git(root, "merge-base", base, "HEAD")
    if merge_base.returncode == 0 and merge_base.stdout.strip():
        return merge_base.stdout.strip()
    rev = git(root, "rev-parse", "--verify", "--quiet", f"{base}^{{commit}}")
    if rev.returncode != 0:
        sys.exit(f"changed-coverage: cannot resolve base ref '{base}'")
    return rev.stdout.strip()


def changed_java_lines(root, base_commit):
    """Map each changed src/main/java file to its set of added/modified line numbers."""
    diff = git(root, "diff", "--unified=0", "--no-color", "--diff-filter=ACMR", base_commit, "--", "*.java")
    if diff.returncode != 0:
        sys.exit(f"changed-coverage: git diff failed: {diff.stderr.strip()}")

    changed = {}
    current = None
    for line in diff.stdout.splitlines():
        if line.startswith("+++ b/"):
            path = line[6:].strip()
            current = path if "/src/main/java/" in path and path.endswith(".java") else None
            if current:
                changed.setdefault(current, set())
        elif current and line.startswith("@@ "):
            new_range = line.split("+", 1)[1].split(" ", 1)[0]
            start, _, count = new_range.partition(",")
            first = int(start)
            length = int(count) if count else 1
            if length > 0:
                changed[current].update(range(first, first + length))
    return changed


class ModuleReport:
    def __init__(self, module, path):
        self.module = module
        self.lines = {}  # (package, sourcefile) -> {line number: covered}
        self.total = 0
        self.covered = 0
        self.available = path.is_file()
        if not self.available:
            return
        report = ET.parse(path).getroot()
        for package in report.findall("package"):
            package_name = package.get("name", "")
            for sourcefile in package.findall("sourcefile"):
                key = (package_name, sourcefile.get("name", ""))
                lines = self.lines.setdefault(key, {})
                for line in sourcefile.findall("line"):
                    lines[int(line.get("nr"))] = int(line.get("ci", "0")) > 0
        for counter in report.findall("counter"):
            if counter.get("type") == "LINE":
                self.covered = int(counter.get("covered", "0"))
                self.total = self.covered + int(counter.get("missed", "0"))
                break
        else:
            for lines in self.lines.values():
                self.total += len(lines)
                self.covered += sum(1 for covered in lines.values() if covered)


def module_of(path):
    parts = Path(path).parts
    if parts[0] == "superagent-plugins" and len(parts) > 1:
        return f"{parts[0]}/{parts[1]}"
    return parts[0]


def pct(covered, total):
    return 100.0 * covered / total if total else 0.0


def status(value, threshold):
    return "PASS" if value >= threshold else "BELOW"


def render(base, base_commit, threshold, reports, changed_stats):
    lines = []
    lines.append("## Changed-line coverage")
    lines.append("")
    lines.append(f"Base: `{base}` (diff from `{base_commit[:12]}`), threshold: **{threshold:.0f}%**")
    lines.append("")
    total_changed = sum(stat["total"] for stat in changed_stats.values())
    total_covered = sum(stat["covered"] for stat in changed_stats.values())
    overall = pct(total_covered, total_changed)
    lines.append("| Scope | Covered / changed lines | Coverage | Threshold | Status |")
    lines.append("| --- | --- | --- | --- | --- |")
    if total_changed:
        lines.append(
            f"| Changed lines (all modules) | {total_covered} / {total_changed} | {overall:.1f}% "
            f"| {threshold:.0f}% | {status(overall, threshold)} |"
        )
    else:
        lines.append(f"| Changed lines (all modules) | 0 / 0 | n/a | {threshold:.0f}% | n/a |")
    for module in sorted(changed_stats):
        stat = changed_stats[module]
        if not stat["total"]:
            continue
        module_pct = pct(stat["covered"], stat["total"])
        lines.append(
            f"| {module} | {stat['covered']} / {stat['total']} | {module_pct:.1f}% "
            f"| {threshold:.0f}% | {status(module_pct, threshold)} |"
        )
    skipped = [m for m in sorted(changed_stats) if not reports[m].available]
    if skipped:
        lines.append("")
        lines.append(f"No JaCoCo report for: {', '.join(f'`{m}`' for m in skipped)} (changed lines skipped).")

    lines.append("")
    lines.append("### Key modules (overall line coverage)")
    lines.append("")
    lines.append("| Module | Covered / lines | Coverage | Threshold | Status |")
    lines.append("| --- | --- | --- | --- | --- |")
    for module, module_threshold in KEY_MODULE_THRESHOLDS.items():
        report = reports.get(module)
        if report is None:
            report = ModuleReport(module, repo / module / JACOCO_XML)
            reports[module] = report
        if not report.available:
            lines.append(f"| {module} | - | n/a | {module_threshold:.0f}% | no report |")
            continue
        value = pct(report.covered, report.total)
        lines.append(
            f"| {module} | {report.covered} / {report.total} | {value:.1f}% "
            f"| {module_threshold:.0f}% | {status(value, module_threshold)} |"
        )
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="origin/main", help="git ref the change is compared against")
    parser.add_argument("--threshold", type=float, default=DEFAULT_THRESHOLD, help="changed-line coverage threshold")
    parser.add_argument("--enforce", action="store_true", help="exit non-zero when thresholds are not met")
    parser.add_argument("--output", help="also write the Markdown report to this file")
    args = parser.parse_args()

    global repo
    repo = repo_root()
    base_commit = diff_base(repo, args.base)
    changed = changed_java_lines(repo, base_commit)

    reports = {}
    changed_stats = {}

    def report_for(module):
        if module not in reports:
            reports[module] = ModuleReport(module, repo / module / JACOCO_XML)
        return reports[module]

    for path, line_numbers in sorted(changed.items()):
        module = module_of(path)
        report = report_for(module)
        stat = changed_stats.setdefault(module, {"covered": 0, "total": 0})
        if not report.available:
            continue
        relative = path.split("/src/main/java/", 1)[1]
        package, _, filename = relative.rpartition("/")
        sourcefile = report.lines.get((package, filename), {})
        for number in line_numbers:
            covered = sourcefile.get(number)
            if covered is None:
                continue  # not executable (comment, blank line, declaration only)
            stat["total"] += 1
            if covered:
                stat["covered"] += 1

    markdown = render(args.base, base_commit, args.threshold, reports, changed_stats)
    sys.stdout.write(markdown)
    if args.output:
        Path(args.output).write_text(markdown, encoding="utf-8")

    if args.enforce:
        failed = []
        total_changed = sum(stat["total"] for stat in changed_stats.values())
        total_covered = sum(stat["covered"] for stat in changed_stats.values())
        if total_changed and pct(total_covered, total_changed) < args.threshold:
            failed.append(
                f"changed lines {pct(total_covered, total_changed):.1f}% < {args.threshold:.0f}%"
            )
        for module, module_threshold in KEY_MODULE_THRESHOLDS.items():
            report = reports.get(module) or ModuleReport(module, repo / module / JACOCO_XML)
            if report.available and pct(report.covered, report.total) < module_threshold:
                failed.append(
                    f"{module} {pct(report.covered, report.total):.1f}% < {module_threshold:.0f}%"
                )
        if failed:
            sys.stderr.write("changed-coverage: below threshold: " + "; ".join(failed) + "\n")
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
