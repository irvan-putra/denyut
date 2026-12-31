"""The appender each gate run writes its history with.

The file it produces is what patuh reads to say where this repository stands, so the parsers, the
duplicate rule and every way a run can end without recording are all driven here. The history
files are written under tmp_path, so nothing touches the repository's own coverage-history.json.
"""

import importlib.util
import json
import os
import runpy
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MODULE = os.path.join(ROOT, "tools", "coverage_point.py")

# Loaded by path, not by name: ci/coverage_point.py is a different module and another test imports
# it as `coverage_point`, so an import by name would hand these tests the wrong file.
_spec = importlib.util.spec_from_file_location("tools_coverage_point", MODULE)
assert _spec is not None and _spec.loader is not None
cp = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(cp)


JACOCO = """<?xml version="1.0" encoding="UTF-8"?>
<report name="denyut">
  <counter type="INSTRUCTION" missed="1" covered="3"/>
  <counter type="BRANCH" missed="2" covered="2"/>
  <counter type="METHOD" missed="0" covered="4"/>
  <counter type="LINE" missed="1" covered="7"/>
</report>
"""

LCOV = """TN:
SF:denyut/core.py
LF:10
LH:9
BRF:4
BRH:3
FNF:2
FNH:2
end_of_record
"""


def quiet(monkeypatch):
    """The formatter is not what these tests are about: npx would be run on every call."""
    monkeypatch.setattr(cp, "through_prettier", lambda path: None)


def test_jacoco_counters_become_percentages_and_counts():
    counts = cp.parse_jacoco(JACOCO)
    assert counts["statements"] == 75.0
    assert counts["statements_covered"] == 3
    assert counts["statements_total"] == 4
    assert counts["branches"] == 50.0
    assert counts["functions"] == 100.0
    assert counts["lines"] == 87.5


def test_a_jacoco_report_with_no_counters_reads_as_nothing():
    assert all(value is None for value in cp.parse_jacoco("<report/>").values())


def test_lcov_takes_the_last_block_and_sets_statements_from_lines():
    counts = cp.parse_lcov(LCOV)
    assert counts["lines"] == 90.0
    assert counts["branches"] == 75.0
    assert counts["functions"] == 100.0
    assert counts["statements"] == counts["lines"]
    assert counts["statements_total"] == counts["lines_total"]


def test_lcov_without_lines_leaves_everything_empty():
    assert cp.parse_lcov("TN:\n")["lines"] is None


def test_istanbul_reads_the_total_block():
    doc = {
        "total": {
            "statements": {"covered": 9, "total": 10},
            "branches": {"covered": 4, "total": 4},
            "functions": {"covered": 1, "total": 2},
            "lines": {"covered": 8, "total": 10},
        }
    }
    counts = cp.parse_istanbul(doc)
    assert counts["statements"] == 90.0
    assert counts["branches"] == 100.0
    assert counts["functions"] == 50.0
    assert counts["lines"] == 80.0


def test_istanbul_skips_a_measure_that_is_not_two_ints():
    doc = {"total": {"statements": {"covered": "nine", "total": 10}}}
    assert cp.parse_istanbul(doc)["statements"] is None
    assert cp.parse_istanbul(None)["lines"] is None


def test_a_history_that_does_not_exist_yet_is_started_today(tmp_path):
    doc = cp.load(str(tmp_path / "none.json"))
    assert doc["points"] == []
    assert doc["started"]


def test_a_history_without_its_own_fields_gets_them(tmp_path):
    path = tmp_path / "history.json"
    path.write_text('{"points": []}', encoding="utf-8")
    doc = cp.load(str(path))
    assert doc["started"]


def test_a_point_is_appended_in_time_order_and_a_rerun_is_refused():
    # append() returns (added, why not) since the keying change: a point is refused by what it
    # measured, not by its run id, and the caller prints the reason.
    doc = {"started": "2026-12-26", "points": []}
    assert cp.append(doc, {"run_id": "2", "run_at": "2026-12-27T00:00:00Z"})[0] is True
    assert cp.append(doc, {"run_id": "1", "run_at": "2026-12-26T00:00:00Z"})[0] is True
    assert [p["run_id"] for p in doc["points"]] == ["1", "2"]
    added, why = cp.append(doc, {"run_id": 1, "run_at": "2026-12-28T00:00:00Z"})
    assert added is False
    assert "already recorded" in why


def test_the_formatter_runs_when_it_can(monkeypatch, tmp_path):
    seen = []

    def record(command, **kwargs):
        seen.append((command, kwargs))

    monkeypatch.setattr(cp.subprocess, "run", record)
    cp.through_prettier(str(tmp_path / "history.json"))
    assert seen and seen[0][0][0] == "npx"
    assert seen[0][1]["check"] is True


def test_a_missing_formatter_keeps_the_plain_form(monkeypatch, capsys):
    def refuse(*args, **kwargs):
        raise OSError("npx not found")

    monkeypatch.setattr(cp.subprocess, "run", refuse)
    cp.through_prettier("history.json")
    assert "prettier unavailable" in capsys.readouterr().err


def test_a_jacoco_run_is_recorded_and_a_second_call_does_not_duplicate(
    tmp_path, monkeypatch, capsys
):
    quiet(monkeypatch)
    report = tmp_path / "jacoco.xml"
    report.write_text(JACOCO, encoding="utf-8")
    history = tmp_path / "history.json"
    argv = [
        "--jacoco",
        str(report),
        "--history",
        str(history),
        "--run-id",
        "77",
        "--now",
        "2026-12-29T00:00:00Z",
    ]
    assert cp.main(argv) == 0
    assert "recorded run 77" in capsys.readouterr().out
    doc = json.loads(history.read_text(encoding="utf-8"))
    assert doc["points"][0]["run_id"] == "77"
    assert doc["points"][0]["run_at"] == "2026-12-29T00:00:00Z"
    assert doc["points"][0]["lines"] == 87.5
    assert cp.main(argv) == 0
    assert "already recorded" in capsys.readouterr().out
    assert len(json.loads(history.read_text(encoding="utf-8"))["points"]) == 1


def test_an_lcov_run_and_an_istanbul_run_are_both_recorded(tmp_path, monkeypatch):
    quiet(monkeypatch)
    lcov = tmp_path / "lcov.info"
    lcov.write_text(LCOV, encoding="utf-8")
    history = tmp_path / "history.json"
    assert (
        cp.main(["--lcov", str(lcov), "--history", str(history), "--run-id", "1"]) == 0
    )
    summary = tmp_path / "coverage-summary.json"
    summary.write_text(
        json.dumps({"total": {"lines": {"covered": 4, "total": 4}}}), encoding="utf-8"
    )
    assert (
        cp.main(
            ["--istanbul", str(summary), "--history", str(history), "--run-id", "2"]
        )
        == 0
    )
    points = json.loads(history.read_text(encoding="utf-8"))["points"]
    assert [p["run_id"] for p in points] == ["1", "2"]
    assert points[1]["lines"] == 100.0


def test_a_rerun_in_the_same_job_gets_the_attempt_on_its_run_id(tmp_path, monkeypatch):
    quiet(monkeypatch)
    monkeypatch.setenv("GITHUB_RUN_ATTEMPT", "2")
    report = tmp_path / "jacoco.xml"
    report.write_text(JACOCO, encoding="utf-8")
    history = tmp_path / "history.json"
    assert (
        cp.main(["--jacoco", str(report), "--history", str(history), "--run-id", "9"])
        == 0
    )
    assert (
        json.loads(history.read_text(encoding="utf-8"))["points"][0]["run_id"] == "9.2"
    )


def test_no_source_named_is_a_usage_error(capsys):
    assert cp.main([]) == 2
    assert "name one of" in capsys.readouterr().err


def test_a_report_with_no_counters_records_nothing(tmp_path, capsys):
    empty = tmp_path / "jacoco.xml"
    empty.write_text("<report/>", encoding="utf-8")
    assert (
        cp.main(
            [
                "--jacoco",
                str(empty),
                "--history",
                str(tmp_path / "h.json"),
                "--run-id",
                "1",
            ]
        )
        == 1
    )
    assert "no counters found" in capsys.readouterr().err


def test_without_a_run_id_nothing_is_recorded(tmp_path, capsys, monkeypatch):
    monkeypatch.delenv("GITHUB_RUN_ID", raising=False)
    report = tmp_path / "jacoco.xml"
    report.write_text(JACOCO, encoding="utf-8")
    assert (
        cp.main(["--jacoco", str(report), "--history", str(tmp_path / "h.json")]) == 2
    )
    assert "no run id" in capsys.readouterr().err


def test_the_file_runs_as_a_script(tmp_path, monkeypatch):
    """The last line of the file: run as a program, it records and exits clean.

    The formatter is refused here rather than run, which is also the arm a machine without npx
    takes: the point is written and the log says so.
    """

    def refuse(*args, **kwargs):
        raise OSError("npx not found")

    monkeypatch.setattr("subprocess.run", refuse)
    report = tmp_path / "jacoco.xml"
    report.write_text(JACOCO, encoding="utf-8")
    history = tmp_path / "history.json"
    monkeypatch.setattr(
        sys,
        "argv",
        [
            "coverage_point.py",
            "--jacoco",
            str(report),
            "--history",
            str(history),
            "--run-id",
            "5",
        ],
    )
    try:
        runpy.run_path(MODULE, run_name="__main__")
    except SystemExit as stop:
        assert stop.code == 0
    else:
        raise AssertionError("the script did not exit")
    assert json.loads(history.read_text(encoding="utf-8"))["points"][0]["run_id"] == "5"


def test_a_point_with_the_same_measurement_is_refused_whatever_its_run():
    """The keying change: a record commit started the next run, whose new run id made a new point,
    whose commit started another run. A point is refused by what it measured - the commit, the tree
    and the figures - not by its run id, so the chain cannot form."""
    doc = {"started": "2026-12-26", "points": []}
    first = {
        "run_id": "1",
        "run_at": "2026-12-27T00:00:00Z",
        "commit": "abc",
        "tree": "def",
        "statements": 100.0,
        "branches": 100.0,
        "functions": 100.0,
        "lines": 100.0,
    }
    assert cp.append(doc, first)[0] is True
    again = dict(first, run_id="2", run_at="2026-12-28T00:00:00Z")
    added, why = cp.append(doc, again)
    assert added is False
    assert "already recorded" in why
    assert len(doc["points"]) == 1
