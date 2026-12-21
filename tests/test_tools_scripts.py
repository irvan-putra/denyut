"""The tools that run as scripts, held to what they promise.

Each of these is a gate or a fetch that CI depends on, so the test runs the
script the way the workflow does and then checks the failure it exists for.
"""

import hashlib
import io
import os
import pathlib
import runpy
import sys
import types
import zipfile

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

ROOT = os.path.join(os.path.dirname(__file__), "..")
GATES = os.path.join(ROOT, "tools", "check-local-gemma-gates.py")


def test_the_gemma_gates_pass_on_this_repository(monkeypatch, capsys):
    monkeypatch.setattr(sys, "argv", [GATES])
    try:
        runpy.run_path(GATES, run_name="__main__")
    except SystemExit as stop:
        assert stop.code in (0, None)
    out = capsys.readouterr().out
    assert "PASS: LocalGemma has no activation gate left" in out
    assert "PASS: LocalModelWork activation gate" in out


def test_a_gate_that_no_longer_matches_fails_the_check(tmp_path, monkeypatch):
    pkg = tmp_path / "android/app/src/main/java/com/vanipy/denyut"
    pkg.mkdir(parents=True)
    (pkg / "LocalGemma.java").write_text(
        "private static final boolean ACTIVATION_REVIEWED = true;"
    )
    (pkg / "LocalModelWork.java").write_text(
        "public static boolean activationAllowed() { return false; }"
    )
    tools = tmp_path / "tools"
    tools.mkdir()
    script = tools / "check-local-gemma-gates.py"
    script.write_text(open(GATES).read())
    monkeypatch.setattr(sys, "argv", [str(script)])
    with pytest.raises(SystemExit) as stop:
        runpy.run_path(str(script), run_name="__main__")
    assert "LocalGemma has no activation gate left" in str(stop.value.code)


def test_a_gate_that_comes_back_fails_the_check(monkeypatch, capsys):
    # The absence of the LocalGemma gate is the invariant, so a source that has one again is the
    # failure that line exists for. This is the check itself, on the repository's own script, not a
    # copy: a copy would leave the raise unmeasured.
    monkeypatch.setattr(
        pathlib.Path,
        "read_text",
        lambda self, *a, **k: (
            "private static final boolean ACTIVATION_REVIEWED = true;"
        ),
    )
    with pytest.raises(SystemExit) as stop:
        runpy.run_path(GATES, run_name="__main__")
    assert "LocalGemma has no activation gate left" in str(stop.value.code)


def make_wheel(binary):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("deltachat_rpc_server/deltachat-rpc-server", binary)
    return buf.getvalue()


def test_the_fetch_writes_the_binary_when_the_digest_matches(tmp_path, monkeypatch):
    from tools import fetch_rpc_server as fetch

    wheel = make_wheel(b"rpc-binary")
    monkeypatch.setattr(
        fetch.urllib.request, "urlopen", lambda url, timeout: io.BytesIO(wheel)
    )
    monkeypatch.setattr(fetch, "SHA256", hashlib.sha256(wheel).hexdigest())
    out = tmp_path / "librpcserver.so"
    monkeypatch.setattr(fetch, "OUT", str(out))
    fetch.main()
    assert out.read_bytes() == b"rpc-binary"


def test_a_wheel_that_does_not_match_its_digest_is_refused(tmp_path, monkeypatch):
    from tools import fetch_rpc_server as fetch

    wheel = make_wheel(b"rpc-binary")
    monkeypatch.setattr(
        fetch.urllib.request, "urlopen", lambda url, timeout: io.BytesIO(wheel)
    )
    monkeypatch.setattr(fetch, "SHA256", "0" * 64)
    out = tmp_path / "librpcserver.so"
    monkeypatch.setattr(fetch, "OUT", str(out))
    with pytest.raises(SystemExit) as stop:
        fetch.main()
    assert "sha256 mismatch" in str(stop.value.code)
    assert not out.exists()


def test_the_repository_gate_script_fails_when_a_gate_is_not_false(monkeypatch, capsys):
    # Every source reads as an empty class, so both files are wrong at once. The LocalGemma check
    # passes on that: its invariant is the absence of a gate, and "class X {}" has none. The pin on
    # LocalModelWork's answer is what has to fail, which is the first real failure the script hits.
    monkeypatch.setattr(pathlib.Path, "read_text", lambda self, *a, **k: "class X {}")
    with pytest.raises(SystemExit) as stop:
        runpy.run_path(GATES, run_name="__main__")
    assert "LocalModelWork activation gate is missing" in str(stop.value.code)
    assert "PASS: LocalGemma has no activation gate left" in capsys.readouterr().out


def test_running_the_fetch_script_writes_the_binary(tmp_path, monkeypatch):
    from tools import fetch_rpc_server as fetch

    wheel = make_wheel(b"rpc-binary")
    monkeypatch.setattr(
        fetch.urllib.request, "urlopen", lambda url, timeout: io.BytesIO(wheel)
    )
    monkeypatch.setattr(
        hashlib,
        "sha256",
        lambda data=None: types.SimpleNamespace(hexdigest=lambda: fetch.SHA256),
    )
    monkeypatch.chdir(tmp_path)
    (tmp_path / os.path.dirname(fetch.OUT)).mkdir(parents=True)
    runpy.run_path(
        os.path.join(ROOT, "tools", "fetch_rpc_server.py"), run_name="__main__"
    )
    assert (tmp_path / fetch.OUT).read_bytes() == b"rpc-binary"
