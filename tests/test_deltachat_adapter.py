"""Contract test for the DeltaChat adapter without a running DeltaChat:
deltachat_rpc_client (senyap's client) is stubbed in sys.modules so the
adapter module imports on any Python version, and a fake rpc object
verifies the send path and reminder firing."""

import importlib
import os
import sys
import types

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))


def load_adapter():
    # stub deltachat_rpc_client and its submodules
    pkg = types.ModuleType("deltachat_rpc_client")

    class NewMessage:
        pass

    ev = types.ModuleType("deltachat_rpc_client.events")
    ev.__dict__["NewMessage"] = NewMessage
    pkg.__dict__["events"] = ev

    client = types.ModuleType("deltachat_rpc_client.client")

    class Bot:
        def __init__(self, account, hooks=None):
            self.account = account
            self.hooks = hooks or []

        def run_forever(self):
            self.ran = True

    client.__dict__["Bot"] = Bot

    dc = types.ModuleType("deltachat_rpc_client.deltachat")

    class DeltaChat:
        def __init__(self, rpc):
            self.rpc = rpc

        def get_all_accounts(self):
            return []

        def add_account(self):
            return FakeAccount()

    dc.__dict__["DeltaChat"] = DeltaChat

    rpcmod = types.ModuleType("deltachat_rpc_client.rpc")

    class Rpc:
        def __init__(self, accounts_dir=None):
            self.accounts_dir = accounts_dir

        def __enter__(self):
            return self

        def __exit__(self, *exc):
            return False

    rpcmod.__dict__["Rpc"] = Rpc

    sys.modules["deltachat_rpc_client"] = pkg
    sys.modules["deltachat_rpc_client.events"] = ev
    sys.modules["deltachat_rpc_client.client"] = client
    sys.modules["deltachat_rpc_client.deltachat"] = dc
    sys.modules["deltachat_rpc_client.rpc"] = rpcmod
    sys.modules.pop("denyut.deltachat_bot", None)
    mod = importlib.import_module("denyut.deltachat_bot")
    return mod, Bot


class FakeAccount:
    def __init__(self):
        self.configured = True
        self.added = []

    def is_configured(self):
        return self.configured

    def get_info(self):
        return types.SimpleNamespace(addr="bot@example.org")

    def add_transport_from_qr(self, qr):
        self.added.append(qr)

    def set_config_from_qr(self, qr):
        self.added.append(qr)

    def configure(self):
        pass

    def get_qr_code(self):
        return "DCACCOUNT:https://nine.testrun.org/new"


class FakeMsg:
    def __init__(self, text, from_id=42, chat_id=7):
        self.text = text
        self.from_id = from_id
        self.chat_id = chat_id


class FakeEvent:
    def __init__(self, msg):
        self.msg = msg


class FakeRpc:
    def __init__(self):
        self.sent = []

    def send_msg(self, accid, chat_id, data):
        self.sent.append((accid, chat_id, data["text"]))
        return 1

    def get_all_account_ids(self):
        return [1]

    def get_chat_id_by_contact_id(self, accid, contact_id):
        return 700 + contact_id


class FakeBot:
    def __init__(self):
        self.rpc = FakeRpc()


def test_adapter_routes_and_replies(tmp_path, monkeypatch):
    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    mod, _ = load_adapter()
    bot = FakeBot()
    mod.on_message(bot, 1, FakeEvent(FakeMsg("/note adapter works")))
    assert bot.rpc.sent[-1][2].startswith("Noted (1)")
    mod.on_message(bot, 1, FakeEvent(FakeMsg("/notes")))
    assert "adapter works" in bot.rpc.sent[-1][2]


def test_adapter_fires_due_reminders(tmp_path, monkeypatch):
    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    mod, _ = load_adapter()
    bot = FakeBot()
    assistant = mod.get_assistant()
    assistant.handle("/remind 1s ping", sender="42", now=1000.0)
    monkeypatch.setattr("time.time", lambda: 1002.0)
    mod.fire_due(bot, 1)
    assert (1, 742, "Reminder: ping") in bot.rpc.sent
    # fires once only
    bot.rpc.sent.clear()
    mod.fire_due(bot, 1)
    assert bot.rpc.sent == []


def test_an_empty_message_is_ignored(tmp_path, monkeypatch):
    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    mod, _ = load_adapter()
    bot = FakeBot()
    mod.on_message(bot, 1, FakeEvent(FakeMsg("   ")))
    assert bot.rpc.sent == []


def test_the_reminder_timer_polls_and_survives_an_rpc_error(tmp_path, monkeypatch):
    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    mod, _ = load_adapter()
    bot = FakeBot()
    mod.get_assistant().handle("/remind 1s ping", sender="42", now=1000.0)
    monkeypatch.setattr("time.time", lambda: 1002.0)

    started = {}

    class Thread:
        def __init__(self, target, daemon):
            started["target"] = target
            started["daemon"] = daemon

        def start(self):
            started["started"] = True

    monkeypatch.setattr(mod.threading, "Thread", Thread)
    mod.start_timer(bot)
    assert started["started"] is True
    assert started["daemon"] is True

    ticks = {"n": 0}

    def sleep(seconds):
        ticks["n"] += 1
        if ticks["n"] > 2:
            raise StopIteration

    monkeypatch.setattr(mod.time, "sleep", sleep)

    polls = {"n": 0}

    def get_all_account_ids():
        polls["n"] += 1
        if polls["n"] == 2:
            raise RuntimeError("rpc hiccup")
        return [1]

    monkeypatch.setattr(bot.rpc, "get_all_account_ids", get_all_account_ids)

    with pytest.raises(StopIteration):
        started["target"]()
    assert (1, 742, "Reminder: ping") in bot.rpc.sent


def test_serving_the_module_runs_the_bot(tmp_path, monkeypatch):
    import runpy

    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    _mod, Bot = load_adapter()
    ran = []
    monkeypatch.setattr(Bot, "run_forever", lambda self: ran.append(self.hooks))
    monkeypatch.setattr(sys, "argv", ["denyut.deltachat_bot", "serve"])
    sys.modules.pop("denyut.deltachat_bot", None)
    with pytest.raises(SystemExit) as exc:
        runpy.run_module("denyut.deltachat_bot", run_name="__main__")
    assert exc.value.code == 0
    assert ran and ran[0] and ran[0][0][1].__name__ == "NewMessage"


def test_init_configures_from_a_qr_payload(tmp_path, monkeypatch):
    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    mod, _ = load_adapter()
    monkeypatch.setattr(
        sys,
        "argv",
        ["denyut.deltachat_bot", "init", "DCACCOUNT:https://nine.testrun.org/new"],
    )
    made = []
    monkeypatch.setattr(mod, "FakeAccount", FakeAccount, raising=False)
    monkeypatch.setattr(
        mod, "_first_account", lambda rpc: made.append(FakeAccount()) or made[-1]
    )
    assert mod.main(["init", "DCACCOUNT:https://nine.testrun.org/new"]) == 0
    assert made[0].added == ["DCACCOUNT:https://nine.testrun.org/new"]


def test_config_sets_account_values(tmp_path, monkeypatch):
    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    mod, _ = load_adapter()
    seen = {}

    class Acct(FakeAccount):
        def set_config(self, key, value=None):
            seen[key] = value

        def get_config(self, key):
            return seen.get(key)

    monkeypatch.setattr(mod, "_first_account", lambda rpc: Acct())
    assert mod.main(["config", "displayname", "Denyut"]) == 0
    assert seen == {"displayname": "Denyut"}


def test_config_dir_follows_the_platform(tmp_path, monkeypatch):
    mod, _ = load_adapter()
    monkeypatch.delenv("DENYUT_TEST_STORE", raising=False)
    monkeypatch.delenv("DENYUT_CONFIG_DIR", raising=False)
    monkeypatch.setenv("XDG_CONFIG_HOME", str(tmp_path))
    assert mod.config_dir() == tmp_path / "denyut"
    monkeypatch.delenv("XDG_CONFIG_HOME")
    monkeypatch.setattr(mod.sys, "platform", "darwin")
    assert (
        mod.config_dir()
        == mod.Path.home() / "Library" / "Application Support" / "denyut"
    )
    monkeypatch.setattr(mod.sys, "platform", "linux")
    assert mod.config_dir() == mod.Path.home() / ".config" / "denyut"
    monkeypatch.setenv("DENYUT_CONFIG_DIR", str(tmp_path / "explicit"))
    assert mod.config_dir() == tmp_path / "explicit"


def test_init_accepts_a_plain_invite_link(tmp_path, monkeypatch):
    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    mod, _ = load_adapter()
    made = []
    monkeypatch.setattr(
        mod, "_first_account", lambda rpc: made.append(FakeAccount()) or made[-1]
    )
    assert mod.main(["init", "OPENPGP4FPR:abc"]) == 0
    assert made[0].added == ["OPENPGP4FPR:abc"]


def test_link_prints_the_qr_or_says_it_is_unconfigured(tmp_path, monkeypatch, capsys):
    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    mod, _ = load_adapter()
    account = FakeAccount()
    monkeypatch.setattr(mod, "_first_account", lambda rpc: account)
    assert mod.main(["link"]) == 0
    assert "DCACCOUNT:https://nine.testrun.org/new" in capsys.readouterr().out
    account.configured = False
    assert mod.main(["link"]) == 1
    assert "not configured" in capsys.readouterr().err


def test_serve_refuses_an_unconfigured_account(tmp_path, monkeypatch, capsys):
    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    mod, _ = load_adapter()
    account = FakeAccount()
    account.configured = False
    monkeypatch.setattr(mod, "_first_account", lambda rpc: account)
    assert mod.main(["serve"]) == 1
    assert "not configured" in capsys.readouterr().err


def test_config_rejects_an_odd_number_of_arguments(tmp_path, monkeypatch, capsys):
    monkeypatch.setenv("DENYUT_TEST_STORE", str(tmp_path))
    mod, _ = load_adapter()
    assert mod.main(["config", "displayname"]) == 2
    assert "key value" in capsys.readouterr().err
