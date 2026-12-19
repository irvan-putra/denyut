"""The two-account chat test, driven without a relay.

The rpc object is a fake and deltachat2 is stubbed for MessageData, so the
scenario runs against the real Assistant and only the transport is pretend.
"""

import importlib.util
import os
import sys
import types

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)

_spec = importlib.util.spec_from_file_location(
    "ci_chat_test", os.path.join(ROOT, "tools", "ci-chat-test.py")
)
assert _spec is not None and _spec.loader is not None
chat_test = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(chat_test)

from denyut.core import Assistant  # noqa: E402

BEHAVIOR = os.path.join(ROOT, "behavior.json")


class Incoming:
    def __init__(self, chat_id, msg_id):
        self.chat_id = chat_id
        self.msg_id = msg_id


class FakeTransport:
    def __init__(self, replies):
        self.replies = replies

    def call(self, name, accid, msg_id):
        assert name == "get_message"
        return {"text": self.replies[msg_id - 1]}


class FakeRpc:
    """Sends to the real Assistant and hands its reply back as an event."""

    def __init__(self, assistant, chat_id=7):
        self.assistant = assistant
        self.chat_id = chat_id
        self.replies = []
        self.transport = FakeTransport(self.replies)

    def send_msg(self, accid, chat_id, data):
        self.replies.append(self.assistant.handle(data.text, sender="peer"))

    def get_next_event(self):
        return types.SimpleNamespace(event=Incoming(self.chat_id, len(self.replies)))


class FastClock:
    """A clock that runs out at once, so a wait that would block does not."""

    def __init__(self):
        self.now = 0.0

    def time(self):
        self.now += 0.01
        return self.now


def stub_deltachat(monkeypatch):
    module = types.ModuleType("deltachat2")
    module.__dict__["MessageData"] = lambda text: types.SimpleNamespace(text=text)
    monkeypatch.setitem(sys.modules, "deltachat2", module)


def test_a_bot_that_says_nothing_fails_the_scenario(tmp_path, monkeypatch, capsys):
    stub_deltachat(monkeypatch)
    monkeypatch.setattr(chat_test, "time", FastClock())

    class Silent(FakeRpc):
        def send_msg(self, accid, chat_id, data):
            self.replies.append("")

    a = Assistant(behavior_path=BEHAVIOR, store_dir=str(tmp_path))
    assert chat_test._run_scenario(Silent(a), 1, 7, Incoming) == 1
    assert "CHAT SCENARIO FAIL" in capsys.readouterr().out


# --- main(): the host half of the round trip, driven by a scripted rpc -------

import contextlib  # noqa: E402
import runpy  # noqa: E402

import pytest  # noqa: E402


class EventTypeConfigureProgress:
    def __init__(self, progress, comment=""):
        self.progress = progress
        self.comment = comment


class EventTypeSecurejoinJoinerProgress:
    def __init__(self, progress, contact_id):
        self.progress = progress
        self.contact_id = contact_id


class EventTypeIncomingMsg:
    def __init__(self, chat_id, msg_id):
        self.chat_id = chat_id
        self.msg_id = msg_id


class Filler:
    """An event the script must ignore."""


class Event:
    def __init__(self, event):
        self.event = event


class Clock:
    def __init__(self):
        self.now = 1000.0

    def time(self):
        return self.now

    def sleep(self, seconds):
        self.now += seconds


class ScriptedRpc:
    """The rpc the script talks to: scripted events in, sent messages out."""

    def __init__(
        self,
        clock,
        events=(),
        accounts=(1,),
        contacts=None,
        chats=None,
        texts=None,
        chat_after=None,
    ):
        self.clock = clock
        self.events = list(events)
        self.accounts = list(accounts)
        self.contacts = dict(contacts or {})
        self.chats = dict(chats or {})
        self.texts = dict(texts or {})
        self.sent = []
        self.created_chats = []
        self.chat_lookups = 0
        self.chat_after = chat_after
        self.transport = self

    def call(self, name, accid, msg_id):
        assert name == "get_message"
        return {"text": self.texts.get(msg_id, "")}

    def get_all_account_ids(self):
        return self.accounts

    def start_io_for_all_accounts(self):
        pass

    def lookup_contact_id_by_addr(self, accid, address):
        return self.contacts.get(address, 0)

    def get_chat_id_by_contact_id(self, accid, contact_id):
        self.chat_lookups += 1
        if self.chat_after is not None and self.chat_lookups < self.chat_after:
            return 0
        return self.chats.get(contact_id, 0)

    def create_chat_by_contact_id(self, accid, contact_id):
        self.created_chats.append(contact_id)
        return 900 + contact_id

    def send_msg(self, accid, chat_id, data):
        self.sent.append((accid, chat_id, data.text))

    def add_account(self):
        return 1

    def set_config(self, accid, key, value):
        pass

    def add_transport_from_qr(self, accid, qr):
        self.transport_qr = qr

    def secure_join(self, accid, qr):
        self.joined = qr

    def get_next_event(self):
        if self.events:
            return Event(self.events.pop(0))
        self.clock.now += 1
        return Event(Filler())


class NoThread:
    """The watchdog must not run during a test; its own test calls it."""

    made = []

    def __init__(self, target, daemon):
        self.target = target
        self.daemon = daemon
        NoThread.made.append(self)

    def start(self):
        pass


def script_the_host(monkeypatch, rpc, clock=None):
    """deltachat2 as the script imports it, plus the rpc's own clock and no thread."""
    clock = clock or getattr(rpc, "clock", None) or Clock()
    types_module = types.ModuleType("deltachat2.types")
    types_module.__dict__.update(
        EventTypeConfigureProgress=EventTypeConfigureProgress,
        EventTypeIncomingMsg=EventTypeIncomingMsg,
        EventTypeSecurejoinJoinerProgress=EventTypeSecurejoinJoinerProgress,
    )
    transport_module = types.ModuleType("deltachat2.transport")
    transport_module.__dict__["IOTransport"] = lambda accounts_dir: (
        contextlib.nullcontext(object())
    )
    rpc_module = types.ModuleType("deltachat2.rpc")
    rpc_module.__dict__["Rpc"] = lambda transport: rpc
    dc2 = types.ModuleType("deltachat2")
    dc2.__dict__["MessageData"] = lambda text: types.SimpleNamespace(text=text)
    monkeypatch.setitem(sys.modules, "deltachat2", dc2)
    monkeypatch.setitem(sys.modules, "deltachat2.rpc", rpc_module)
    monkeypatch.setitem(sys.modules, "deltachat2.transport", transport_module)
    monkeypatch.setitem(sys.modules, "deltachat2.types", types_module)
    monkeypatch.setattr(chat_test, "time", clock)
    NoThread.made = []
    monkeypatch.setattr(chat_test, "threading", types.SimpleNamespace(Thread=NoThread))
    return clock


def run_main(monkeypatch, *argv):
    monkeypatch.setattr(sys, "argv", ["ci-chat-test.py", *argv])
    return chat_test.main()


def test_an_unknown_scenario_is_refused(monkeypatch, capsys):
    assert run_main(monkeypatch, "-", "-", "tok", "--scenario", "bogus") == 1
    assert "unknown scenario" in capsys.readouterr().out


def test_a_scenario_needs_restore_mode(monkeypatch, capsys):
    assert run_main(monkeypatch, "-", "-", "tok", "--scenario", "notes-reminders") == 1
    assert "--scenario requires restore mode" in capsys.readouterr().out


def test_restore_mode_needs_the_peer_address(monkeypatch, capsys):
    assert run_main(monkeypatch, "-", "-", "tok", "--accounts-dir", "/tmp/acc") == 1
    assert "restore mode requires --peer-address" in capsys.readouterr().out


def test_a_restored_directory_holding_two_accounts_is_refused(
    monkeypatch, capsys, tmp_path
):
    rpc = ScriptedRpc(Clock(), accounts=(1, 2))
    script_the_host(monkeypatch, rpc)
    code = run_main(
        monkeypatch,
        "-",
        "-",
        "tok",
        "--accounts-dir",
        str(tmp_path),
        "--peer-address",
        "peer@example.org",
    )
    assert code == 1
    assert "expected exactly 1" in capsys.readouterr().out


def test_an_unknown_peer_contact_is_refused(monkeypatch, capsys, tmp_path):
    rpc = ScriptedRpc(Clock(), contacts={})
    script_the_host(monkeypatch, rpc)
    code = run_main(
        monkeypatch,
        "-",
        "-",
        "tok",
        "--accounts-dir",
        str(tmp_path),
        "--peer-address",
        "peer@example.org",
    )
    assert code == 1
    assert "no existing contact for peer address" in capsys.readouterr().out


def test_restore_mode_sends_the_token_over_the_existing_chat(
    monkeypatch, capsys, tmp_path
):
    rpc = ScriptedRpc(
        Clock(),
        events=[Filler(), EventTypeIncomingMsg(9, 1)],
        contacts={"peer@example.org": 5},
        chats={5: 9},
        texts={1: "echo: tok"},
    )
    script_the_host(monkeypatch, rpc)
    code = run_main(
        monkeypatch,
        "-",
        "-",
        "tok",
        "--accounts-dir",
        str(tmp_path),
        "--peer-address",
        "peer@example.org",
    )
    assert code == 0
    assert rpc.sent == [(1, 9, "/echo tok")]
    assert "CHAT PASS" in capsys.readouterr().out


def test_a_missing_chat_is_created_for_the_known_contact(monkeypatch, tmp_path):
    rpc = ScriptedRpc(
        Clock(),
        events=[EventTypeIncomingMsg(905, 1)],
        contacts={"peer@example.org": 5},
        chats={},
        texts={1: "/echo tok"},
    )
    script_the_host(monkeypatch, rpc)
    code = run_main(
        monkeypatch,
        "-",
        "-",
        "tok",
        "--accounts-dir",
        str(tmp_path),
        "--peer-address",
        "peer@example.org",
    )
    assert code == 0
    assert rpc.created_chats == [5]
    assert rpc.sent == [(1, 905, "/echo tok")]


def test_create_mode_configures_joins_and_waits_for_the_chat(
    monkeypatch, capsys, tmp_path
):
    invite = tmp_path / "invite.txt"
    invite.write_text("dcaccount-invite\n", encoding="utf-8")
    rpc = ScriptedRpc(
        Clock(),
        events=[
            EventTypeConfigureProgress(1000),
            EventTypeSecurejoinJoinerProgress(1000, contact_id=5),
            EventTypeIncomingMsg(9, 1),
        ],
        chats={5: 9},
        texts={1: "echo: tok"},
        chat_after=2,
    )
    script_the_host(monkeypatch, rpc)
    code = run_main(monkeypatch, "https://relay.example/new", str(invite), "tok")
    out = capsys.readouterr().out
    assert code == 0
    assert rpc.joined == "dcaccount-invite"
    assert rpc.transport_qr == "DCACCOUNT:https://relay.example/new"
    assert rpc.sent == [(1, 9, "/echo tok")]
    assert "secure-join completed" in out and "CHAT PASS" in out


def test_a_chat_that_never_appears_is_created_after_the_join(monkeypatch, tmp_path):
    invite = tmp_path / "invite.txt"
    invite.write_text("dcaccount-invite", encoding="utf-8")
    rpc = ScriptedRpc(
        Clock(),
        events=[
            EventTypeConfigureProgress(1000),
            EventTypeSecurejoinJoinerProgress(1000, contact_id=5),
            EventTypeIncomingMsg(905, 1),
        ],
        chats={},
        texts={1: "/echo tok"},
    )
    script_the_host(monkeypatch, rpc)
    code = run_main(monkeypatch, "https://relay.example/new", str(invite), "tok")
    assert code == 0
    assert rpc.created_chats == [5]
    assert rpc.sent == [(1, 905, "/echo tok")]


def test_a_failed_configuration_ends_the_run(monkeypatch, capsys, tmp_path):
    invite = tmp_path / "invite.txt"
    invite.write_text("dcaccount-invite", encoding="utf-8")
    rpc = ScriptedRpc(Clock(), events=[EventTypeConfigureProgress(0, "no relay")])
    script_the_host(monkeypatch, rpc)
    code = run_main(monkeypatch, "https://relay.example/new", str(invite), "tok")
    assert code == 1
    assert "peer configuration failed: no relay" in capsys.readouterr().out


def test_a_round_trip_that_never_completes_fails_the_phase(
    monkeypatch, capsys, tmp_path
):
    invite = tmp_path / "invite.txt"
    invite.write_text("dcaccount-invite", encoding="utf-8")
    rpc = ScriptedRpc(Clock(), events=[])
    script_the_host(monkeypatch, rpc)
    code = run_main(monkeypatch, "https://relay.example/new", str(invite), "tok")
    assert code == 1
    assert "CHAT FAIL: did not complete (phase=configure)" in capsys.readouterr().out


def fake_scenario(monkeypatch, ok=True, step=""):
    module = types.ModuleType("ci_chat_scenario")
    module.__dict__["new_marker"] = lambda: "dnt-test"

    def run(send, wait, marker, clock, log):
        send("probe")
        seen = wait(lambda t: t == "second", 1)
        log(f"scenario saw {seen}")
        return ok, step

    module.__dict__["run"] = run
    monkeypatch.setitem(sys.modules, "ci_chat_scenario", module)


def test_the_scenario_runs_after_the_echo_check(monkeypatch, capsys, tmp_path):
    fake_scenario(monkeypatch)
    rpc = ScriptedRpc(
        Clock(),
        events=[EventTypeIncomingMsg(9, 1), Filler(), EventTypeIncomingMsg(9, 2)],
        contacts={"peer@example.org": 5},
        chats={5: 9},
        texts={1: "/echo tok", 2: "second"},
    )
    script_the_host(monkeypatch, rpc)
    code = run_main(
        monkeypatch,
        "-",
        "-",
        "tok",
        "--accounts-dir",
        str(tmp_path),
        "--peer-address",
        "peer@example.org",
        "--scenario",
        "notes-reminders",
    )
    out = capsys.readouterr().out
    assert code == 0
    assert "CHAT SCENARIO PASS" in out
    assert "scenario saw second" in out
    assert rpc.sent[-1] == (1, 9, "probe")


def test_a_failed_scenario_names_its_step(monkeypatch, capsys, tmp_path):
    fake_scenario(monkeypatch, ok=False, step="note-archive")
    rpc = ScriptedRpc(
        Clock(),
        events=[EventTypeIncomingMsg(9, 1)],
        contacts={"peer@example.org": 5},
        chats={5: 9},
        texts={1: "/echo tok"},
    )
    script_the_host(monkeypatch, rpc)
    code = run_main(
        monkeypatch,
        "-",
        "-",
        "tok",
        "--accounts-dir",
        str(tmp_path),
        "--peer-address",
        "peer@example.org",
        "--scenario",
        "notes-reminders",
    )
    out = capsys.readouterr().out
    assert code == 1
    assert "CHAT SCENARIO FAIL: step note-archive" in out


def test_the_watchdog_ends_a_stuck_run(monkeypatch, capsys, tmp_path):
    invite = tmp_path / "invite.txt"
    invite.write_text("dcaccount-invite", encoding="utf-8")
    rpc = ScriptedRpc(Clock(), events=[])
    script_the_host(monkeypatch, rpc)
    exits = []
    monkeypatch.setattr(chat_test.os, "_exit", lambda code: exits.append(code))
    run_main(monkeypatch, "https://relay.example/new", str(invite), "tok")
    assert len(NoThread.made) == 1
    assert NoThread.made[0].daemon is True
    NoThread.made[0].target()
    assert exits == [1]
    assert "CHAT FAIL: overall timeout" in capsys.readouterr().out


def test_running_the_file_itself_exits_with_the_result(monkeypatch, capsys):
    monkeypatch.setattr(
        sys, "argv", ["ci-chat-test.py", "-", "-", "tok", "--scenario", "x"]
    )
    with pytest.raises(SystemExit) as stop:
        runpy.run_path(
            os.path.join(ROOT, "tools", "ci-chat-test.py"), run_name="__main__"
        )
    assert stop.value.code == 1
