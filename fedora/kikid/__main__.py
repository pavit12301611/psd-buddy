"""kikid entry point.

  kikid               run the daemon (D-Bus + scheduler) — used by the systemd unit
  kikid --ask "..."   one-shot chat from the terminal (works without the extension)
  kikid --brief       print a daily briefing
  kikid --talk        hands-free Live Talk in the terminal
  kikid --reset       clear the conversation session"""
import argparse
import sys

from . import brain, store, tools


def main() -> int:
    parser = argparse.ArgumentParser(prog="kikid", description="Kiki — laptop assistant daemon")
    parser.add_argument("--ask", metavar="TEXT", help="one-shot question")
    parser.add_argument("--brief", action="store_true", help="print a daily briefing")
    parser.add_argument("--talk", action="store_true", help="hands-free voice loop")
    parser.add_argument("--hub", action="store_true", help="open the 'My Day with Kiki' dashboard")
    parser.add_argument("--connect", action="store_true", help="open AI connections (API keys & models)")
    parser.add_argument("--reset", action="store_true", help="clear the session")
    args = parser.parse_args()

    if args.hub:
        from .hub import run as hub_run
        return hub_run()

    if args.connect:
        from .connections import run as connect_run
        return connect_run()

    if args.reset:
        brain.reset()
        print("session cleared")
        return 0

    if args.ask or args.brief or args.talk:
        tools.UI.notify = lambda t, b: print(f"[{t}] {b}")
        tools.UI.set_state = lambda s: None
        tools.UI.push = lambda r, t: None

        def cli_confirm(message: str) -> bool:
            print(f"\n⚠️  Kiki wants to: {message}")
            return input("Approve? [y/N] ").strip().lower() in ("y", "yes")

        def cli_ask(question: str, options: list) -> str:
            print(f"\n❓ {question}")
            for i, option in enumerate(options, 1):
                print(f"  {i}. {option}")
            raw = input("> ").strip()
            if raw.isdigit() and 1 <= int(raw) <= len(options):
                return options[int(raw) - 1]
            return raw or (options[0] if options else "")

        if sys.stdin.isatty():
            tools.UI.confirm = cli_confirm
            tools.UI.ask = cli_ask
        if args.brief:
            print(tools.dispatch("daily_briefing", {}))
            return 0
        if args.talk:
            brain.live_talk()
            return 0
        print(brain.chat(args.ask))
        return 0

    # Full daemon mode — needs PyGObject (preinstalled on Fedora Workstation).
    try:
        from gi.repository import GLib
    except ImportError:
        print("kikid: python3-gobject is required for daemon mode "
              "(dnf install python3-gobject)", file=sys.stderr)
        return 1
    from . import briefing, bus
    bus.publish(None)
    briefing.start()
    print("kiki daemon up — say hi from the bubble ☁️")
    GLib.MainLoop().run()
    return 0


if __name__ == "__main__":
    sys.exit(main())
