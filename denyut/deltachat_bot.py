"""DeltaChat transport adapter.

Runs the assistant as a DeltaChat bot using the senyap fork of chatmail/core
(`deltachat-rpc-client` from https://github.com/irvan-putra/senyap), which is
where the PinnedMessagesChanged event lives. Requires Python >= 3.11. The bot
has its own chatmail account; nobody can reach it without the invite QR
code/link.

This module is the ONLY DeltaChat-specific file; the core is transport
agnostic and unit-tested without any DeltaChat dependency.

Usage:
  python -m denyut.deltachat_bot init DCACCOUNT:https://nine.testrun.org/new
  python -m denyut.deltachat_bot config displayname "Denyut"
  python -m denyut.deltachat_bot link     # prints invite link/QR
  python -m denyut.deltachat_bot serve

The client needs a deltachat-rpc-server binary on PATH; senyap publishes the
musl build as a release asset with a sha256 to check.
"""

import argparse
import os
import sys
import threading
import time
from pathlib import Path

from deltachat_rpc_client import events
from deltachat_rpc_client.client import Bot
from deltachat_rpc_client.deltachat import DeltaChat
from deltachat_rpc_client.rpc import Rpc

from .core import Assistant

APP_NAME = "denyut"
REMINDER_POLL_SECONDS = 30
_assistant = None


def config_dir() -> Path:
    """The account store: the same place deltabot-cli kept it."""
    for var in ("DENYUT_TEST_STORE", "DENYUT_CONFIG_DIR"):
        if os.environ.get(var):
            return Path(os.environ[var])
    if sys.platform == "darwin":
        return Path.home() / "Library" / "Application Support" / APP_NAME
    base = os.environ.get("XDG_CONFIG_HOME") or str(Path.home() / ".config")
    return Path(base) / APP_NAME


def get_assistant(store_dir=None):
    global _assistant
    if _assistant is None:
        _assistant = Assistant(store_dir=str(store_dir or config_dir()))
    return _assistant


def on_message(bot, accid, event):
    text = (event.msg.text or "").strip()
    if not text:
        return
    sender = str(event.msg.from_id)
    reply = get_assistant().handle(text, sender=sender)
    bot.rpc.send_msg(accid, event.msg.chat_id, {"text": reply})
    fire_due(bot, accid)


def fire_due(bot, accid):
    for sender, text in get_assistant().due_reminders():
        chat_id = bot.rpc.get_chat_id_by_contact_id(accid, int(sender))
        if chat_id:
            bot.rpc.send_msg(accid, chat_id, {"text": "Reminder: " + text})


def start_timer(bot, _cli=None):
    def loop():
        while True:
            time.sleep(REMINDER_POLL_SECONDS)
            try:
                for accid in bot.rpc.get_all_account_ids():
                    fire_due(bot, accid)
            except Exception:
                pass

    threading.Thread(target=loop, daemon=True).start()


def _open_rpc():
    return Rpc(accounts_dir=str(config_dir()))


def _first_account(rpc):
    deltachat = DeltaChat(rpc)
    accounts = deltachat.get_all_accounts()
    return accounts[0] if accounts else deltachat.add_account()


def cmd_init(qr: str) -> int:
    with _open_rpc() as rpc:
        account = _first_account(rpc)
        if qr.startswith("DCACCOUNT:") or qr.startswith("DCACCOUNT"):
            account.add_transport_from_qr(qr)
        else:
            account.set_config_from_qr(qr)
        account.configure()
        print(account.get_info().addr)
    return 0


def cmd_link() -> int:
    with _open_rpc() as rpc:
        account = _first_account(rpc)
        if not account.is_configured():
            print("not configured yet: run init first", file=sys.stderr)
            return 1
        print(account.get_qr_code())
    return 0


def cmd_config(pairs) -> int:
    with _open_rpc() as rpc:
        account = _first_account(rpc)
        for key, value in pairs:
            account.set_config(key, value)
        print(account.get_config(pairs[0][0]) if pairs else "")
    return 0


def cmd_serve() -> int:
    with _open_rpc() as rpc:
        account = _first_account(rpc)
        if not account.is_configured():
            print("not configured yet: run init first", file=sys.stderr)
            return 1
        bot = Bot(account, [(on_message, events.NewMessage)])
        start_timer(bot)
        bot.run_forever()
    return 0


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(prog=APP_NAME)
    sub = parser.add_subparsers(dest="command", required=True)
    init = sub.add_parser("init", help="configure the bot account from a QR payload")
    init.add_argument("qr", help="DCACCOUNT:https://... or a Delta Chat invite link")
    sub.add_parser("link", help="print the invite link")
    cfg = sub.add_parser(
        "config", help="set account config values, e.g. config displayname Denyut"
    )
    cfg.add_argument("pairs", nargs="+", metavar="key value")
    sub.add_parser("serve", help="run the bot")
    args = parser.parse_args(argv)

    if args.command == "init":
        return cmd_init(args.qr)
    if args.command == "link":
        return cmd_link()
    if args.command == "config":
        pairs = args.pairs
        if len(pairs) % 2:
            print("config needs key value pairs", file=sys.stderr)
            return 2
        return cmd_config([(pairs[i], pairs[i + 1]) for i in range(0, len(pairs), 2)])
    return cmd_serve()


if __name__ == "__main__":
    sys.exit(main())
