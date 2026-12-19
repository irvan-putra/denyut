"""Offline qualification of the VENDORED core the Android app actually runs.

The app does not import the repository-root Python core. `android_bot.py`
builds its Assistant from its own copy at android/app/src/main/python/, with
that directory's behavior.json. So a skill added to the root core is not in
the APK unless the vendored copy has it too, and a test that only drives the
root core cannot see the difference.

This file drives the vendored copy directly, so the commands are answered by
the code that ships on the phone, and it pins the vendored core files to the
root copies so the two cannot drift apart silently again.

`deltachat_bot.py` and `local_android.py` are deliberately not compared: the
Android copy carries its own adapter and local-model bridge.
"""

import importlib.util
import json
import os
import sys

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
VENDOR = os.path.join(REPO_ROOT, "android", "app", "src", "main", "python")
VENDOR_PKG = os.path.join(VENDOR, "denyut")
VENDOR_BEHAVIOR = os.path.join(VENDOR, "behavior.json")

# Files that must be identical in the root core and the copy the app runs.
SHARED = [
    (os.path.join("denyut", "core.py"), os.path.join(VENDOR_PKG, "core.py")),
    (
        os.path.join("denyut", "skills", "memory.py"),
        os.path.join(VENDOR_PKG, "skills", "memory.py"),
    ),
    (os.path.join("behavior.json"), VENDOR_BEHAVIOR),
]


def load_vendored():
    """Import the vendored package under a private name so both copies can load."""
    name = "vendored_denyut"
    if name not in sys.modules:
        spec = importlib.util.spec_from_file_location(
            name,
            os.path.join(VENDOR_PKG, "__init__.py"),
            submodule_search_locations=[VENDOR_PKG],
        )
        assert spec is not None and spec.loader is not None
        mod = importlib.util.module_from_spec(spec)
        sys.modules[name] = mod
        spec.loader.exec_module(mod)
    return importlib.import_module(name + ".core")


class Spy:
    def __init__(self):
        self.prompts = []

    def complete(self, system, history, text):
        self.prompts.append(system)
        return "ok"


def make(tmp_path, journal=False):
    cfg = json.load(open(VENDOR_BEHAVIOR))
    cfg["skills"]["memory"]["journal"] = journal
    path = tmp_path / "b.json"
    path.write_text(json.dumps(cfg))
    return load_vendored().Assistant(behavior_path=str(path), store_dir=str(tmp_path))


def test_vendored_core_files_match_the_root_copies():
    for root_rel, vendor_path in SHARED:
        root_path = os.path.join(REPO_ROOT, root_rel)
        assert os.path.exists(vendor_path), "missing in the app's copy: " + vendor_path
        assert open(root_path, "rb").read() == open(vendor_path, "rb").read(), (
            root_rel + " and the app's copy have drifted apart; the app runs the "
            "copy under android/app/src/main/python/, so a skill added to the root "
            "core is not in the APK until the copy has it too"
        )


def test_vendored_behavior_enables_the_memory_skill():
    cfg = json.load(open(VENDOR_BEHAVIOR))
    assert cfg["skills"]["memory"]["enabled"] is True


def test_android_copy_answers_remember_memory_and_forget(tmp_path):
    a = make(tmp_path)
    assert "no remembered facts" in a.handle("/memory", sender="u1")
    assert "Remembered (1)" in a.handle("/remember I prefer short answers", sender="u1")
    assert "1. I prefer short answers" in a.handle("/memory", sender="u1")
    assert "kept in archive" in a.handle("/forget 1", sender="u1")
    assert "no remembered facts" in a.handle("/memory", sender="u1")
    assert "No fact with that number" in a.handle("/forget 3", sender="u1")


def test_android_copy_puts_remembered_facts_in_the_model_prompt(tmp_path):
    a = make(tmp_path)
    a.backend = Spy()
    a.handle("/remember I live in Jakarta", sender="u1")
    a.handle("hello", sender="u1")
    a.handle("hello", sender="u2")
    assert "I live in Jakarta" in a.backend.prompts[0]
    assert "Jakarta" not in a.backend.prompts[1]


def test_android_copy_recall_journal(tmp_path):
    a = make(tmp_path)
    assert "journal is off" in a.handle("/recall plan", sender="u1")
    (tmp_path / "j").mkdir()
    b = make(tmp_path / "j", journal=True)
    b.handle("dentist on friday", sender="u1", now=1_700_000_000)
    assert "dentist on friday" in b.handle("/recall dentist", sender="u1")
