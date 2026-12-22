#!/usr/bin/env python3
"""Checks that a world without tall settings is the same as in the official Paper build this fork is based on.

Both servers generate the same chunks from the same seed, one after the other, and all block, biome, light and heightmap
data is compared. Then this fork loads the world of Paper, saves it again, and Paper has to accept the result.

Usage: compare_with_paper.py --jar <paperclip jar> --work <directory> --logs <directory>
"""
import argparse
import gzip
import hashlib
import io
import json
import os
import re
import shutil
import struct
import sys
import traceback
import urllib.request
import zlib

from run_client_test import download
from server import Server

BUILDS = "https://fill.papermc.io/v3/projects/paper/versions/26.3/builds"
SECTION_KEYS = ("Y", "block_states", "biomes", "BlockLight", "SkyLight", "starlight.blocklight_state", "starlight.skylight_state")
RADIUS = 5


def official_paper(directory, commit):
    request = urllib.request.Request(BUILDS, headers={"User-Agent": "MyPineapplePaper tests (https://github.com/MaxLananas/MyPineapplePaper)"})
    with urllib.request.urlopen(request, timeout=60) as response:
        builds = json.load(response)
    build = next(build for build in builds if any(change["sha"].startswith(commit) for change in build["commits"]))
    artifact = build["downloads"]["server:default"]
    path = os.path.join(directory, artifact["name"])
    download(artifact["url"], path)
    with open(path, "rb") as handle:
        if hashlib.sha256(handle.read()).hexdigest() != artifact["checksums"]["sha256"]:
            raise OSError("wrong checksum of " + artifact["url"])
    return build["id"], path


def read_nbt(data):
    stream = io.BytesIO(data)

    def number(form):
        return struct.unpack(">" + form, stream.read(struct.calcsize(form)))[0]

    def text():
        return stream.read(number("H")).decode("utf-8", "surrogatepass")

    def value(kind):
        if kind in (1, 2, 3, 4, 5, 6):
            return number(" bhiqfd"[kind])
        if kind == 7:
            return stream.read(number("i"))
        if kind == 8:
            return text()
        if kind == 9:
            inner = number("b")
            return [value(inner) for _ in range(number("i"))]
        if kind == 10:
            result = {}
            while True:
                inner = number("b")
                if inner == 0:
                    return result
                name = text()
                result[name] = value(inner)
        if kind == 11:
            count = number("i")
            return struct.unpack(">%di" % count, stream.read(4 * count))
        if kind == 12:
            count = number("i")
            return struct.unpack(">%dq" % count, stream.read(8 * count))
        raise ValueError("unknown tag %d" % kind)

    kind = number("b")
    text()
    return value(kind)


def read_region(path):
    with open(path, "rb") as handle:
        data = handle.read()
    for index in range(1024 if len(data) >= 8192 else 0):
        location = struct.unpack(">I", data[index * 4:index * 4 + 4])[0]
        if location:
            start = (location >> 8) * 4096
            length, compression = struct.unpack(">IB", data[start:start + 5])
            payload = data[start + 5:start + 4 + length]
            yield read_nbt({1: gzip.decompress, 2: zlib.decompress, 3: bytes}[compression](payload))


def read_world(directory):
    """All finished chunks of the overworld, reduced to what must not differ."""
    chunks = {}
    for root, _, files in os.walk(directory):
        if os.path.basename(root) != "region" or "nether" in root or "end" in root:
            continue
        for name in files:
            for chunk in read_region(os.path.join(root, name)):
                position = (chunk["xPos"], chunk["zPos"])
                if chunk.get("Status") == "minecraft:full" and max(abs(position[0]), abs(position[1])) <= RADIUS:
                    chunks[position] = {
                        "sections": [{key: section.get(key) for key in SECTION_KEYS} for section in chunk["sections"]],
                        "Heightmaps": chunk["Heightmaps"],
                        "yPos": chunk["yPos"],
                        "keys": sorted(chunk),
                    }
    return chunks


def generate(server, logs):
    server.start(logs)
    start = server.command("forceload add %d %d %d %d" % (-RADIUS * 16, -RADIUS * 16, RADIUS * 16, RADIUS * 16))
    server.wait_for(r"force loaded", 300, start)
    # Leaves time for light and for water that started to flow
    for _ in range(2):
        server.wait_for(r"There are", 60, server.command("list"))
    start = server.command("save-all flush")
    server.wait_for(r"Saved the game", 120, start)
    server.stop()


def main():
    parser = argparse.ArgumentParser()
    for option in ("jar", "work", "logs"):
        parser.add_argument("--" + option, required=True)
    arguments = parser.parse_args()
    shutil.rmtree(arguments.work, ignore_errors=True)
    os.makedirs(arguments.work)
    results = []
    servers = []
    try:
        with open("gradle.properties", encoding="utf-8") as handle:
            commit = re.search(r"^paperRef=(\w+)", handle.read(), re.M).group(1)
        build, paper_jar = official_paper(arguments.work, commit)
        properties = {"level-seed": "pineapple", "spawn-monsters": "false", "spawn-animals": "false"}
        for name, jar in (("official-paper", paper_jar), ("this-fork", arguments.jar), ("this-fork-again", arguments.jar)):
            server = Server(jar, os.path.join(arguments.work, name), name, properties=properties)
            servers.append(server)
            generate(server, arguments.logs)
        paper, fork, again = (read_world(server.directory) for server in servers)
        results.append(("Paper %d and this fork saved the same chunks" % build, len(paper) == (2 * RADIUS + 1) ** 2 and paper.keys() == fork.keys(), "%d and %d chunks" % (len(paper), len(fork))))
        different = [position for position in paper if paper[position] != fork.get(position)]
        # The order in which neighbouring chunks are decorated is not fixed, not even between two runs of the same server
        noise = [position for position in fork if fork[position] != again.get(position)]
        results.append(("every chunk is identical", len(different) <= len(noise), "%d of %d chunks differ from Paper, %d differ between two runs of this fork: %s" % (len(different), len(paper), len(noise), different[:8])))
        results.append(("chunks have the same tags", all(paper[position]["keys"] == fork[position]["keys"] for position in paper if position in fork), str(sorted(set(sum((chunk["keys"] for chunk in fork.values()), []))))))

        # The same world is opened by this fork, saved, and opened by Paper again
        moved = Server(arguments.jar, servers[0].directory, "this-fork-with-paper-world")
        servers.append(moved)
        moved.start(arguments.logs)
        start = moved.command("setblock 0 300 0 minecraft:diamond_block")
        moved.wait_for(r"Changed the block at 0, 300, 0", 60, start)
        moved.stop()
        results.append(("a world of Paper opens without problems", not moved.problems(), "; ".join(moved.problems()[:5])))
        back = Server(paper_jar, servers[0].directory, "paper-with-world-from-this-fork")
        servers.append(back)
        back.start(arguments.logs)
        start = back.command("execute if block 0 300 0 minecraft:diamond_block run say it is there")
        back.wait_for(r"it is there", 60, start)
        back.stop()
        results.append(("Paper opens the world again", not back.problems(), "; ".join(back.problems()[:5])))
    except Exception as ex:  # pylint: disable=broad-except
        traceback.print_exc()
        results.append(("test run", False, str(ex)))
    finally:
        for server in servers:
            server.kill()

    failed = [result for result in results if not result[1]]
    lines = ["### Normal worlds compared with Paper: %d of %d passed" % (len(results) - len(failed), len(results))]
    lines += ["- %s %s%s" % ("✅" if success else "❌", name, " (%s)" % details[:900] if details else "") for name, success, details in results]
    with open(os.path.join(arguments.logs, "paper-comparison.summary"), "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines) + "\n")
    print("\n".join(lines))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
