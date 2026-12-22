#!/usr/bin/env python3
"""Lets many simulated players climb a tall world at the same time.

Usage: run_bot_test.py --jar <paperclip jar> --plugin <HeightTests jar> --work <directory> --logs <directory> [--count 20]
"""
import argparse
import glob
import os
import re
import subprocess
import sys
import threading
import traceback

from server import Server

HERE = os.path.dirname(os.path.abspath(__file__))


def main():
    parser = argparse.ArgumentParser()
    for option in ("jar", "plugin", "work", "logs"):
        parser.add_argument("--" + option, required=True)
    parser.add_argument("--count", type=int, default=20)
    arguments = parser.parse_args()
    results = []
    notes = []
    bots = None
    server = Server(
        arguments.jar, os.path.join(arguments.work, "bot-server"), "bot-server", plugin=arguments.plugin, memory="3G",
        tall_worlds="{everest: {min-y: -64, max-y: 10239}}", properties={"max-players": "100"},
    )
    # Hidden ores are filled in later, which must not mix up the order of chunks and window moves
    with open(os.path.join(server.directory, "config", "paper-world-defaults.yml"), "w", encoding="utf-8") as handle:
        handle.write("anticheat:\n  anti-xray:\n    enabled: true\n    engine-mode: 2\n    max-block-height: 2000\n")
    # The bots climb 100 blocks per second, which is not what this is about
    with open(os.path.join(server.directory, "spigot.yml"), "w", encoding="utf-8") as handle:
        handle.write("settings:\n  moved-too-quickly-multiplier: 100.0\n")
    try:
        server.start(arguments.logs)
        jars = glob.glob(os.path.join(server.directory, "versions", "*", "*.jar")) + glob.glob(os.path.join(server.directory, "libraries", "**", "*.jar"), recursive=True)
        java = os.path.join(os.environ["JAVA_HOME"], "bin", "java") if "JAVA_HOME" in os.environ else "java"
        work = os.path.join(arguments.work, "bots")
        os.makedirs(work, exist_ok=True)
        bots = subprocess.Popen(
            [java, "-Xmx2G", "--enable-native-access=ALL-UNNAMED", "-cp", os.pathsep.join(map(os.path.abspath, jars)), os.path.join(HERE, "bots", "Bots.java"), "25565", str(arguments.count)],
            cwd=work, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace",
        )
        watchdog = threading.Timer(560, bots.kill)
        watchdog.start()
        clients = {}
        ended = None
        with open(os.path.join(arguments.logs, "bots.log"), "w", encoding="utf-8") as log:
            for line in bots.stdout:
                log.write(line)
                match = re.match(r"BOT (\S+) (.*)", line)
                if match:
                    clients[match.group(1)] = dict(entry.split("=", 1) for entry in match.group(2).split(" ", 8))
                if line.startswith("FAILED"):
                    results.append((line.strip()[:500], False, ""))
                if line.strip() in ("HOLD", "TIMEOUT"):
                    ended = line.strip()
                    break
        results.append(("%d bots reach the top" % arguments.count, ended == "HOLD" and len(clients) == arguments.count, "%d bots, %s" % (len(clients), ended)))
        notes.append("server memory with %d players: %d MB resident (-Xmx3G)" % (arguments.count, server.resident_megabytes()))

        start = server.command("heighttest bots")
        _, end = server.wait_for(r"DONE bots", 60, start)
        positions = {match.group(1): float(match.group(2)) for match in (re.search(r"BOT (\S+) y=(\S+) world=everest", line) for line in server.lines[start:end]) if match}
        wrong = [name for name, client in clients.items() if abs(positions.get(name, 0.0) - float(client["altitude"])) > 0.001]
        results.append(("server and bots agree on the altitude", clients and not wrong, "for example " + ", ".join("%s: %s" % entry for entry in list(positions.items())[:3]) if not wrong else str(wrong)))
        moves = sorted({int(client["windowMoves"]) for client in clients.values()})
        results.append(("the window moved several times", moves and moves[0] >= 8, "%s times" % moves))
        columns = sum(int(client["checkedColumns"]) for client in clients.values())
        results.append(("terrain is right in every window", columns > 100000 and all(client["problem"] == "null" for client in clients.values()), "%d columns compared with the mountain" % columns))
        problems = [line for line in server.problems() if "Can't keep up" not in line]
        results.append(("no errors in the server log", not problems, "; ".join(problems[:5])))
        notes.append("%d chunks and %d MB sent" % (sum(int(client["chunks"]) for client in clients.values()), sum(int(client["megabytes"]) for client in clients.values())))
        notes += [line.split("INFO ")[-1] for line in server.lines[start:end] if "INFO LOAD" in line]
        notes.append("bots put back by the server: %d times" % sum(int(client["correctedMoves"]) for client in clients.values()))
        notes.append("warnings that the server cannot keep up: %d" % sum("Can't keep up" in line for line in server.lines))
        bots.stdin.write("\n")
        bots.stdin.flush()
        bots.wait(60)
        watchdog.cancel()
        server.stop()
    except Exception as ex:  # pylint: disable=broad-except
        traceback.print_exc()
        results.append(("test run", False, str(ex)))
    finally:
        if bots and bots.poll() is None:
            bots.kill()
        server.kill()

    failed = [result for result in results if not result[1]]
    lines = ["### Simulated players: %d of %d passed" % (len(results) - len(failed), len(results))]
    lines += ["- %s %s%s" % ("✅" if success else "❌", name, " (%s)" % details[:900] if details else "") for name, success, details in results]
    lines += ["", "Measured:"] + ["- " + note for note in notes]
    with open(os.path.join(arguments.logs, "bot-test.summary"), "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines) + "\n")
    print("\n".join(lines))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
