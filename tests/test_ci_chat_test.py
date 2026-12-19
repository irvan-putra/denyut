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
    module.MessageData = lambda text: types.SimpleNamespace(text=text)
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
