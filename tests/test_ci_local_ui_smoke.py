"""The emulator UI smoke, held to its own parsing and its own failures.

adb is replaced by a fake that returns a canned hierarchy, so these run
anywhere: they check what the script does with a tree, not what a device
draws.
"""

import importlib.util
import os
import runpy
import subprocess
import sys
import xml.etree.ElementTree as ET

import pytest

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)

_spec = importlib.util.spec_from_file_location(
    "ci_local_ui_smoke", os.path.join(ROOT, "tools", "ci-local-ui-smoke.py")
)
assert _spec is not None and _spec.loader is not None
smoke = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(smoke)


def tree(xml):
    return ET.fromstring(xml)


HIERARCHY = """<hierarchy>
  <node text="Denyut" bounds="[0,0][1080,200]" />
  <node text="" content-desc="Settings" bounds="[0,200][1080,300]" />
  <node text="" scrollable="true" bounds="[0,300][1080,2000]" />
</hierarchy>"""


def test_text_lookups_read_the_tree():
    root = tree(HIERARCHY)
    assert smoke.nodes(root, "Denyut")[0].attrib["bounds"] == "[0,0][1080,200]"
    assert smoke.nodes(root, "Nope") == []
    assert smoke.assert_text(root, "Denyut") is not None
    assert smoke.contains(root, "Settings")
    assert not smoke.contains(root, "Nothing here")
    assert smoke.assert_contains(root, "Sett") is not None


def test_a_missing_text_is_a_failure_with_diagnostics(capsys):
    root = tree(HIERARCHY)
    with pytest.raises(AssertionError):
        smoke.assert_text(root, "Missing")
    assert "UI_DIAG_BEGIN" in capsys.readouterr().out
    with pytest.raises(AssertionError):
        smoke.assert_contains(root, "Missing")


def test_bounds_are_read_and_bad_ones_refused():
    node = tree('<node text="a" bounds="[10,20][110,220]"/>')
    assert smoke.parse_bounds(node) == (10, 20, 110, 220)
    with pytest.raises(AssertionError):
        smoke.parse_bounds(tree('<node text="a" bounds="nonsense"/>'))
    with pytest.raises(AssertionError):
        smoke.parse_bounds(tree('<node text="a" bounds="[10,20][10,220]"/>'))


def test_the_tap_target_minimum_comes_from_the_density():
    assert smoke.minimum_tap_target_pixels("Physical density: 480") == 144
    assert (
        smoke.minimum_tap_target_pixels("Physical density: 160\nOverride density: 420")
        == 126
    )
    with pytest.raises(AssertionError):
        smoke.minimum_tap_target_pixels("no density here")
    with pytest.raises(AssertionError):
        smoke.minimum_tap_target_pixels("Physical density: 99999")


def test_a_node_is_tall_enough_to_tap_or_it_is_not():
    assert smoke.tap_target_has_minimum_height(tree('<node bounds="[0,0][100,60]"/>'))
    assert not smoke.tap_target_has_minimum_height(
        tree('<node bounds="[0,0][100,20]"/>')
    )


def screen(*rows):
    """A hierarchy: the first row is the scrollable container, the rest are its children."""
    body = "".join(rows)
    return f'<hierarchy><node scrollable="true" bounds="[0,0][1080,3000]">{body}</node></hierarchy>'


MAIN = screen(
    '<node text="Status: stopped" bounds="[0,0][1080,200]" />',
    '<node text="Start bot" enabled="true" bounds="[0,200][1080,400]" />',
    '<node text="Stop bot" enabled="true" bounds="[0,400][1080,600]" />',
    '<node text="Run self-test" enabled="true" bounds="[0,600][1080,800]" />',
    '<node text="Optional local Gemma (experimental)" bounds="[0,800][1080,1000]" />',
    '<node text="Select existing verified owner contact" enabled="true" bounds="[0,1000][1080,1200]" />',
    '<node text="Revoke model owner access" enabled="true" bounds="[0,1200][1080,1400]" />',
    '<node text="Choose downloaded model file" enabled="true" bounds="[0,1400][1080,1600]" />',
    '<node text="Load local model" enabled="false" bounds="[0,1600][1080,1800]" />',
    '<node text="Unload local model" enabled="false" bounds="[0,1800][1080,2000]" />',
    '<node text="Cancel file import" enabled="true" bounds="[0,2000][1080,2200]" />',
    '<node text="Third-party licenses and notices" enabled="true" bounds="[0,2200][1080,2400]" />',
)
PICKER = screen(
    '<node text="No eligible owner contact" bounds="[0,0][1080,200]" />',
    '<node text="This picker never creates accounts or pairs contacts." bounds="[0,200][1080,400]" />',
    '<node text="OK" enabled="true" bounds="[0,400][1080,600]" />',
)
IMPORT = screen(
    '<node text="Import 2.59 GB model file?" bounds="[0,0][1080,200]" />',
    '<node text="This app will not download it." bounds="[0,200][1080,400]" />',
    '<node text="Cancel" enabled="true" bounds="[0,400][1080,600]" />',
)
NOTICES = screen(
    '<node text="Third-party licenses and notices" enabled="true" bounds="[0,0][1080,200]" />',
    '<node text="LiteRT-LM Android API 0.19.1" bounds="[0,200][1080,400]" />',
    '<node text="Apache License" bounds="[0,400][1080,600]" />',
    '<node text="Close" enabled="true" bounds="[0,600][1080,800]" />',
)
SCREENS = {"main": MAIN, "picker": PICKER, "import": IMPORT, "notices": NOTICES}
NEXT = {
    ("main", "Select existing verified owner contact"): "picker",
    ("picker", "OK"): "main",
    ("main", "Choose downloaded model file"): "import",
    ("import", "Cancel"): "main",
    ("main", "Third-party licenses and notices"): "notices",
    ("notices", "Close"): "main",
}


class FakeAdb:
    """adb, answering from a script: taps move between screens."""

    def __init__(self):
        self.screen = "main"
        self.taps = []
        self.swipes = 0

    def __call__(self, *args):
        joined = " ".join(args)
        if joined.startswith("devices"):
            return "List of devices attached\nemulator-5554\tdevice"
        if joined == "shell wm density":
            return "Physical density: 420"
        if joined.startswith("shell cat"):
            return SCREENS[self.screen]
        if joined.startswith("shell uiautomator dump"):
            return ""
        if joined.startswith("shell input tap"):
            x, y = int(args[3]), int(args[4])
            label = self._at(x, y).attrib.get("text", "")
            self.taps.append(label)
            self.screen = NEXT.get((self.screen, label), self.screen)
            return ""
        if joined.startswith("shell input swipe"):
            self.swipes += 1
            return ""
        return ""

    def _at(self, x, y):
        root = ET.fromstring(SCREENS[self.screen])
        hits = []
        for node in root.iter("node"):
            left, top, right, bottom = smoke.parse_bounds(node)
            if left <= x < right and top <= y < bottom:
                hits.append(((right - left) * (bottom - top), node))
        if not hits:
            raise AssertionError(f"nothing to tap at {x},{y}")
        return min(hits, key=lambda hit: hit[0])[1]


class FakeClock:
    """A clock that advances a little per reading, so waits resolve without waiting."""

    def __init__(self):
        self.now = 0.0

    def monotonic(self):
        self.now += 0.6
        return self.now

    def sleep(self, seconds):
        self.now += seconds


def fake_adb(monkeypatch):
    fake = FakeAdb()
    monkeypatch.setattr(smoke, "adb", fake)
    monkeypatch.setattr(smoke, "time", FakeClock())

    class Done:
        returncode = 0
        stdout = ""

    def run(cmd, **kwargs):
        out = kwargs.get("stdout")
        if out is not None and hasattr(out, "write"):
            out.write(b"\x89PNG\r\n\x1a\nfake")
        return Done()

    monkeypatch.setattr(smoke.subprocess, "run", run)
    return fake


def test_the_whole_smoke_runs_against_a_scripted_device(tmp_path, monkeypatch, capsys):
    fake = fake_adb(monkeypatch)
    monkeypatch.setattr(smoke, "OUT", tmp_path)
    smoke.main()
    out = capsys.readouterr().out
    assert "PASS: account-free UI smoke" in out
    assert "SCREENSHOT_BEGIN main-top-normal-font.png" in out
    assert "Select existing verified owner contact" in fake.taps
    assert "OK" in fake.taps
    assert "Start bot" not in fake.taps
    assert (tmp_path / "third-party-notices.png").is_file()


FLAT = '<hierarchy><node text="Denyut" bounds="[0,0][1080,200]" /></hierarchy>'


def off_top(offset):
    """The main list scrolled down, so 'Status: stopped' sits below the viewport top."""
    return (
        '<hierarchy><node scrollable="true" bounds="[0,0][1080,3000]">'
        f'<node text="Status: stopped" bounds="[0,{offset}][1080,{offset + 200}]" />'
        f'<node text="Start bot" enabled="true" bounds="[0,{offset + 200}][1080,{offset + 400}]" />'
        "</node></hierarchy>"
    )


class Finished:
    """What subprocess.run hands back for an adb call."""

    returncode = 0

    def __init__(self, stdout=""):
        self.stdout = stdout
        self.stderr = ""


def test_adb_shells_out_and_strips_its_output(monkeypatch):
    seen = []

    def run(cmd, **kwargs):
        seen.append((cmd, kwargs))
        return Finished("  emulator-5554\tdevice\n")

    monkeypatch.setattr(smoke.subprocess, "run", run)
    assert smoke.adb("devices", "-l") == "emulator-5554\tdevice"
    assert seen[0][0] == ["adb", "devices", "-l"]
    assert seen[0][1]["check"] is True


def test_a_failed_dump_keeps_the_error_for_the_failure_log(monkeypatch, capsys):
    def broken(*args):
        raise subprocess.CalledProcessError(1, "adb")

    monkeypatch.setattr(smoke, "adb", broken)
    with pytest.raises(subprocess.CalledProcessError):
        smoke.dump()
    assert smoke.LAST_DUMP_ERROR.startswith("CalledProcessError")
    smoke.emit_diagnostics("no tree")
    assert "last_dump_error=CalledProcessError" in capsys.readouterr().out


def test_a_dump_that_is_not_a_tree_is_recorded_too(monkeypatch):
    monkeypatch.setattr(smoke, "adb", lambda *args: "not a tree at all")
    with pytest.raises(ET.ParseError):
        smoke.dump()
    assert smoke.LAST_DUMP_ERROR.startswith("ParseError")


def test_wait_for_rides_out_one_broken_dump(monkeypatch):
    monkeypatch.setattr(smoke, "time", FakeClock())
    calls = []

    def adb(*args):
        calls.append(args)
        if len(calls) == 1:
            raise subprocess.CalledProcessError(1, "adb")
        return MAIN if args[1] == "cat" else ""

    monkeypatch.setattr(smoke, "adb", adb)
    root = smoke.wait_for(lambda r: bool(smoke.nodes(r, "Start bot")), "the main list")
    assert smoke.nodes(root, "Start bot")


def test_wait_for_gives_up_with_the_last_error(monkeypatch):
    monkeypatch.setattr(smoke, "time", FakeClock())
    monkeypatch.setattr(smoke, "adb", lambda *args: "not a tree at all")
    with pytest.raises(AssertionError, match="Timed out waiting for the main list"):
        smoke.wait_for(lambda r: False, "the main list")


def test_the_dialog_wait_reports_a_hierarchy_it_could_never_read(monkeypatch, capsys):
    monkeypatch.setattr(smoke, "time", FakeClock())

    def broken(*args):
        raise subprocess.CalledProcessError(1, "adb")

    monkeypatch.setattr(smoke, "adb", broken)
    with pytest.raises(AssertionError, match="timed out after 30s waiting for main"):
        smoke.wait_for_main_scroll_container("owner picker", "Start bot", ("OK",))
    assert "last hierarchy error" in capsys.readouterr().out


def test_the_scroll_container_must_be_unambiguous():
    with pytest.raises(AssertionError, match="one scrollable container"):
        smoke.scroll_viewport(tree(FLAT))
    with pytest.raises(AssertionError, match="one scrollable container"):
        smoke.scroll_viewport(
            tree(
                '<hierarchy><node scrollable="true" bounds="[0,0][10,10]" />'
                '<node scrollable="true" bounds="[0,0][10,10]" /></hierarchy>'
            )
        )


def test_a_tap_off_the_screen_is_refused():
    root = tree(
        '<hierarchy><node bounds="[0,0][1080,1000]">'
        '<node text="Go" bounds="[0,0][1080,1200]" /></node></hierarchy>'
    )
    with pytest.raises(AssertionError, match="clipped/off-screen"):
        smoke.tap_node(smoke.nodes(root, "Go")[0], root)


def test_a_tap_needs_a_root_view():
    node = tree('<node text="Go" bounds="[0,0][1080,200]" />')
    with pytest.raises(AssertionError, match="No root view"):
        smoke.tap_node(node, tree("<hierarchy></hierarchy>"))


def test_a_tap_on_a_clipped_scroll_child_is_refused():
    root = tree(
        '<hierarchy><node bounds="[0,0][1080,3000]">'
        '<node scrollable="true" bounds="[0,0][1080,1000]">'
        '<node text="Go" bounds="[0,900][1080,1100]" /></node></node></hierarchy>'
    )
    with pytest.raises(AssertionError, match="clipped scroll control"):
        smoke.tap_node(smoke.nodes(root, "Go")[0], root)


def test_an_undersized_tap_target_is_refused(monkeypatch, capsys):
    monkeypatch.setattr(smoke, "TAP_TARGET_MIN_PX", 126)
    root = tree(
        '<hierarchy><node scrollable="true" bounds="[0,0][1080,3000]">'
        '<node text="Go" bounds="[0,0][1080,20]" /></node></hierarchy>'
    )
    with pytest.raises(AssertionError, match="undersized target"):
        smoke.tap_node(smoke.nodes(root, "Go")[0], root)
    assert "shorter than 48dp" in capsys.readouterr().out


def test_a_swipe_stays_inside_the_scroll_container(monkeypatch):
    fake = fake_adb(monkeypatch)
    root = tree(MAIN)
    smoke.swipe_scroll_container(root)
    smoke.swipe_scroll_container(root, "up")
    assert fake.swipes == 2
    with pytest.raises(ValueError, match="Unknown scroll direction"):
        smoke.swipe_scroll_container(root, "sideways")
    with pytest.raises(AssertionError, match="too small for a swipe"):
        smoke.swipe_scroll_container(
            tree(
                '<hierarchy><node scrollable="true" bounds="[0,0][2,4]" /></hierarchy>'
            )
        )


def test_scroll_until_recovers_from_a_broken_dump(monkeypatch):
    monkeypatch.setattr(smoke, "time", FakeClock())
    calls = []

    def adb(*args):
        calls.append(args)
        if len(calls) == 1:
            raise subprocess.CalledProcessError(1, "adb")
        return MAIN if args[1] == "cat" else ""

    monkeypatch.setattr(smoke, "adb", adb)
    root = smoke.scroll_until("Start bot", require_fully_visible=True)
    assert smoke.nodes(root, "Start bot")


def test_scroll_until_stops_when_scrolling_stops_helping(monkeypatch):
    fake = fake_adb(monkeypatch)
    with pytest.raises(AssertionError, match="no scroll progress"):
        smoke.scroll_until("Nothing here")
    assert fake.swipes >= 1


def test_scroll_until_reports_a_list_it_cannot_scroll(monkeypatch, capsys):
    monkeypatch.setattr(smoke, "time", FakeClock())
    monkeypatch.setattr(smoke, "adb", lambda *args: FLAT if args[1] == "cat" else "")
    # The swipe's own refusal is what propagates; the diagnostic says where it happened.
    with pytest.raises(AssertionError, match="one scrollable container"):
        smoke.scroll_until("Nothing here")
    assert "cannot scroll while seeking Nothing here" in capsys.readouterr().out


def test_scroll_until_times_out_with_the_last_hierarchy_error(monkeypatch, capsys):
    monkeypatch.setattr(smoke, "time", FakeClock())
    monkeypatch.setattr(smoke, "adb", lambda *args: "not a tree at all")
    with pytest.raises(AssertionError, match="UI control not reachable"):
        smoke.scroll_until("Nothing here")
    assert "scroll_until timed out after 30s" in capsys.readouterr().out


def test_a_list_without_its_status_line_is_not_at_the_top():
    assert not smoke.is_at_scroll_top(tree(MAIN.replace("Status: stopped", "Starting")))


def test_reset_scroll_to_top_recovers_from_a_broken_dump(monkeypatch):
    monkeypatch.setattr(smoke, "time", FakeClock())
    calls = []

    def adb(*args):
        calls.append(args)
        if len(calls) == 1:
            raise subprocess.CalledProcessError(1, "adb")
        return MAIN if args[1] == "cat" else ""

    monkeypatch.setattr(smoke, "adb", adb)
    root = smoke.reset_scroll_to_top()
    assert smoke.nodes(root, "Status: stopped")
    assert smoke.CURRENT_LABEL == ""


def test_reset_scroll_to_top_scrolls_up_until_the_top(monkeypatch):
    fake = fake_adb(monkeypatch)
    original = fake.__call__
    seen = []

    def adb(*args):
        if args[1] == "cat":
            seen.append(1)
            # One scrolled frame, then the list sits at its origin.
            return off_top(200) if len(seen) == 1 else MAIN
        return original(*args)

    monkeypatch.setattr(smoke, "adb", adb)
    root = smoke.reset_scroll_to_top()
    assert smoke.nodes(root, "Status: stopped")
    assert fake.swipes == 1


def test_reset_scroll_to_top_stops_when_scrolling_stops_helping(monkeypatch):
    monkeypatch.setattr(smoke, "time", FakeClock())
    monkeypatch.setattr(
        smoke, "adb", lambda *args: off_top(200) if args[1] == "cat" else ""
    )
    with pytest.raises(
        AssertionError, match="no scroll progress while returning to top"
    ):
        smoke.reset_scroll_to_top()


def test_reset_scroll_to_top_reports_a_list_it_cannot_scroll(monkeypatch, capsys):
    monkeypatch.setattr(smoke, "time", FakeClock())
    tiny = (
        '<hierarchy><node scrollable="true" bounds="[0,0][2,4]">'
        '<node text="Status: stopped" bounds="[0,100][2,104]" /></node></hierarchy>'
    )
    monkeypatch.setattr(smoke, "adb", lambda *args: tiny if args[1] == "cat" else "")
    with pytest.raises(AssertionError, match="too small for a swipe"):
        smoke.reset_scroll_to_top()
    assert "cannot reset scroll position" in capsys.readouterr().out


def test_reset_scroll_to_top_times_out(monkeypatch, capsys):
    monkeypatch.setattr(smoke, "time", FakeClock())
    state = {"n": 0}

    def adb(*args):
        if args[1] != "cat":
            return ""
        state["n"] += 1
        if state["n"] == 1:
            raise subprocess.CalledProcessError(1, "adb")
        return off_top(200 + state["n"])

    monkeypatch.setattr(smoke, "adb", adb)
    with pytest.raises(AssertionError, match="scroll-to-top timed out after 30s"):
        smoke.reset_scroll_to_top()
    assert "last hierarchy error" in capsys.readouterr().out


def test_a_disabled_control_is_not_tapped(monkeypatch, capsys):
    fake = fake_adb(monkeypatch)
    monkeypatch.setitem(
        SCREENS,
        "main",
        MAIN.replace(
            '<node text="Start bot" enabled="true"',
            '<node text="Start bot" enabled="false"',
        ),
    )
    with pytest.raises(AssertionError, match="Tap target is not enabled"):
        smoke.tap_visible("Start bot")
    assert fake.taps == []
    assert "tap target is not enabled" in capsys.readouterr().out


def test_a_control_that_must_stay_disabled_has_to_say_so():
    with pytest.raises(AssertionError, match="must remain disabled"):
        smoke.assert_disabled(tree(MAIN), "Start bot")


def test_the_smoke_refuses_to_run_without_an_emulator(monkeypatch):
    monkeypatch.setattr(smoke, "time", FakeClock())
    monkeypatch.setattr(smoke, "adb", lambda *args: "List of devices attached\n")
    with pytest.raises(RuntimeError, match="Expected one running emulator"):
        smoke.main()


def test_running_the_file_itself_runs_the_smoke(monkeypatch, tmp_path, capsys):
    fake = FakeAdb()

    def run(cmd, **kwargs):
        if cmd[0] != "adb":
            raise AssertionError(f"unexpected command: {cmd}")
        args = cmd[1:]
        if args == ["exec-out", "screencap", "-p"]:
            kwargs["stdout"].write(b"\x89PNG\r\n\x1a\nfake")
            return Finished()
        return Finished(fake(*args) or "")

    monkeypatch.setattr(smoke.subprocess, "run", run)
    monkeypatch.setattr(smoke.time, "sleep", lambda seconds: None)
    monkeypatch.setenv("DENYUT_UI_OUTPUT", str(tmp_path))
    runpy.run_path(
        os.path.join(ROOT, "tools", "ci-local-ui-smoke.py"), run_name="__main__"
    )
    out = capsys.readouterr().out
    assert "PASS: account-free UI smoke" in out
    assert "SCREENSHOT_BEGIN main-top-normal-font.png" in out


def test_the_dialog_wait_keeps_polling_until_the_dialog_is_gone(monkeypatch):
    monkeypatch.setattr(smoke, "time", FakeClock())
    dumps = []

    def adb(*args):
        if args[1] != "cat":
            return ""
        dumps.append(1)
        return PICKER if len(dumps) == 1 else MAIN

    monkeypatch.setattr(smoke, "adb", adb)
    root = smoke.wait_for_main_scroll_container("owner picker", "Start bot", ("OK",))
    assert smoke.nodes(root, "Start bot")
    assert len(dumps) == 2
