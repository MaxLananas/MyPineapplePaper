#!/usr/bin/env python3
"""Runs a real server with tall worlds: checks, restart, wrong settings, memory.

Usage: run_server_tests.py --jar <paperclip jar> --plugin <HeightTests jar> --work <directory> --logs <directory>
"""
import argparse
import hashlib
import os
import re
import shutil
import sys
import traceback

from server import Server

EVEREST = "{everest: {min-y: -64, max-y: 10239}}"


def phase(server, name, results, timeout=300):
    start = server.command("heighttest " + name)
    match, end = server.wait_for(r"DONE %s passed=(\d+) failed=(\d+)" % name, timeout, start)
    failures = [line for line in server.lines[start:end] if "] FAIL " in line or " FAIL " in line]
    results.append(("in-game phase %s" % name, int(match.group(2)) == 0, "%s checks passed, %s failed" % match.groups()))
    for line in failures:
        results.append((line.split("FAIL ", 1)[1], False, name))
    if failures:
        # What the server had to say about it
        results.append(("log of phase %s" % name, False, " | ".join(line for line in server.lines[start:end] if " PASS " not in line and " FAIL " not in line)[:3000]))
    return [line.split("INFO ", 1)[1] for line in server.lines[start:end] if " INFO MEMORY" in line or "] INFO " in line]


def hash_world(directory):
    digest = hashlib.sha256()
    for root, _, files in sorted(os.walk(directory)):
        for name in sorted(files):
            if name.endswith(".mca"):
                with open(os.path.join(root, name), "rb") as handle:
                    digest.update(name.encode() + handle.read())
    return digest.hexdigest()


def everest_directory(server):
    for root, _, files in os.walk(server.directory):
        if "mypineapplepaper-height.properties" in files:
            return root
    raise AssertionError("no height record was written")


def main():
    parser = argparse.ArgumentParser()
    for option in ("jar", "plugin", "work", "logs"):
        parser.add_argument("--" + option, required=True)
    arguments = parser.parse_args()
    shutil.rmtree(arguments.work, ignore_errors=True)
    results = []
    notes = []
    servers = []

    def check(name, success, details=""):
        results.append((name, bool(success), str(details)))

    def server(name, **options):
        created = Server(arguments.jar, os.path.join(arguments.work, options.pop("directory", name)), name, **options)
        servers.append(created)
        return created

    try:
        tall = server("everest", plugin=arguments.plugin, tall_worlds=EVEREST)
        notes.append("first start: %.1f s" % tall.start(arguments.logs))
        notes += phase(tall, "first", results)
        start = tall.command("heighttest memory")
        for world in ("world", "everest"):
            tall.wait_for(r"INFO MEMORY world=%s " % world, 600, start)
            notes.append("largest classes in memory with 625 chunks of %s:\n```\n%s\n```" % (world, tall.histogram()))
        match, end = tall.wait_for(r"DONE memory passed=(\d+) failed=(\d+)", 120, start)
        check("memory of loaded chunks", match.group(2) == "0")
        notes += [line.split("INFO ")[-1] for line in tall.lines[start:end] if "INFO MEMORY" in line]
        notes.append("resident memory after these phases: %d MB (-Xmx2G)" % tall.resident_megabytes())
        check("no errors in the log", not tall.problems(), "; ".join(tall.problems()[:5]))
        notes.append("stop: %.1f s" % tall.stop())
        check("clean stop", True)

        notes.append("second start: %.1f s" % tall.start(arguments.logs))
        phase(tall, "second", results)
        check("no errors after the restart", not tall.problems(), "; ".join(tall.problems()[:5]))
        tall.stop()

        # Forgetting the settings of a tall world must not delete what was built there
        directory = everest_directory(tall)
        before = hash_world(directory)
        tall.configure("{}")
        tall.start(arguments.logs)
        refused = [line for line in tall.lines if "REFUSED World everest was saved with Y -64 to 10239" in line]
        check("a tall world is not loaded with less height", refused, refused[:1])
        tall.stop()
        check("its files are untouched", hash_world(directory) == before)
        tall.configure(EVEREST)
        tall.start(arguments.logs)
        phase(tall, "second", results)
        tall.stop()

        # A mistake in the settings stops the server before it loads anything
        tall.configure("{everest: {min-y: -64, max-y: 10000}}")
        try:
            tall.start(arguments.logs, 60)
            check("invalid settings are refused", False, "the server started")
            tall.stop()
        except AssertionError:
            message = [line for line in tall.lines if "max-y must be one below a multiple of 16, but is 10000 (try 10015)" in line]
            check("invalid settings are refused", message, message[:1])
        finally:
            tall.kill()

        # The main world with the vanilla generator, and the largest range this server supports
        for name, world, y in (("tall-overworld", "{min-y: -64, max-y: 10239}", 8848), ("largest-overworld", "{min-y: -16384, max-y: 16383}", 16383)):
            overworld = server(name, tall_worlds="{'minecraft:overworld': %s}" % world)
            if name == "tall-overworld":
                # An existing world that becomes taller
                overworld.configure("{}")
                overworld.start(arguments.logs)
                overworld.command("forceload add 0 0 79 79")
                start = overworld.command("setblock 5 319 5 minecraft:gold_block")
                overworld.wait_for(r"Changed the block at 5, 319, 5", 60, start)
                start = overworld.command("setblock 5 320 5 minecraft:gold_block")
                overworld.wait_for(r"That position is out of this world", 60, start)
                overworld.stop()
                overworld.configure("{'minecraft:overworld': %s}" % world)
            notes.append("%s, first start: %.1f s" % (name, overworld.start(arguments.logs)))
            if name == "tall-overworld":
                start = overworld.command("execute if block 5 319 5 minecraft:gold_block run say old block is still there")
                overworld.wait_for(r"old block is still there", 60, start)
                warnings = [line for line in overworld.lines if "/WARN]" in line and "heightmap" in line]
                check("a normal world can become tall", not warnings, warnings[:2])
            overworld.wait_for(r"World world goes from Y", 5)
            overworld.command("forceload add 0 0")
            start = overworld.command("setblock 0 %d 0 minecraft:diamond_block" % y)
            overworld.wait_for(r"Changed the block at 0, %d, 0" % y, 60, start)
            overworld.command("save-all flush")
            overworld.wait_for(r"Saved the game", 120, start)
            check("no errors in %s" % name, not overworld.problems(), "; ".join(overworld.problems()[:5]))
            notes.append("%s, resident memory: %d MB" % (name, overworld.resident_megabytes()))
            overworld.stop()
            overworld.start(arguments.logs)
            start = overworld.command("execute if block 0 %d 0 minecraft:diamond_block run say found at %d" % (y, y))
            overworld.wait_for(r"found at %d" % y, 60, start)
            check("%s keeps a block at Y %d after a restart" % (name, y), True)
            overworld.stop()
    except Exception as ex:  # pylint: disable=broad-except
        traceback.print_exc()
        check("test run", False, ex)
    finally:
        for created in servers:
            created.kill()

    failed = [result for result in results if not result[1]]
    with open(os.path.join(arguments.logs, "server-tests.summary"), "w", encoding="utf-8") as handle:
        handle.write("### Server tests: %d of %d passed\n" % (len(results) - len(failed), len(results)))
        for name, success, details in results:
            handle.write("- %s %s%s\n" % ("✅" if success else "❌", name, " (%s)" % details[:3000] if details else ""))
        handle.write("\nMeasured:\n")
        for note in notes:
            handle.write("- %s\n" % re.sub(r"^\[[^\]]*\]:?\s*", "", note))
    with open(os.path.join(arguments.logs, "server-tests.summary"), encoding="utf-8") as handle:
        print(handle.read())
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
