#!/usr/bin/env python3
"""Joins a server with the unmodified vanilla client and leads it through a tall world.

The client is downloaded from Mojang and drawn in software on a virtual screen, so no graphics card is needed.
Needs: xvfb, openbox, xdotool, imagemagick, webp and OpenGL drivers for software rendering (libglx-mesa0, libgl1-mesa-dri).

Usage: run_client_test.py --jar <paperclip jar> --plugin <HeightTests jar> --work <directory> --logs <directory>
"""
import argparse
import concurrent.futures
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import time
import traceback
import urllib.request

from server import Server

MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
VERSION = "26.3"
PLAYER = "Climber"
DISPLAY = ":99"
SIZE = (960, 540)
# How to get a picture without a graphics card, the first one that works is used
GRAPHICS = {
    "opengl through EGL": ("opengl", {"SDL_VIDEO_FORCE_EGL": "1", "LIBGL_ALWAYS_SOFTWARE": "1"}),
    "opengl through GLX": ("opengl", {"LIBGL_ALWAYS_SOFTWARE": "1"}),
    "vulkan": ("vulkan", {"LIBGL_ALWAYS_SOFTWARE": "1"}),
}
AGENT = {"User-Agent": "MyPineapplePaper tests (https://github.com/MaxLananas/MyPineapplePaper)"}
OPTIONS = {
    "autoJump": "false",
    "chunkSectionFadeInTime": "0.0",
    "enableVsync": "false",
    "fov": "0.25",
    "guiScale": "2",
    "inactivityFpsLimit": '"afk"',
    "joinedFirstServer": "true",
    "maxFps": "30",
    "narrator": "0",
    "onboardAccessibility": "false",
    "pauseOnLostFocus": "false",
    "renderDistance": "8",
    "simulationDistance": "6",
    "skipMultiplayerWarning": "true",
    "soundCategory_master": "0.0",
    "tutorialStep": "none",
}


def download(url, path, sha1=None):
    if os.path.exists(path) and (sha1 is None or digest(path) == sha1):
        return path
    os.makedirs(os.path.dirname(path), exist_ok=True)
    for attempt in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=AGENT), timeout=60) as response, open(path + ".part", "wb") as handle:
                shutil.copyfileobj(response, handle)
            if sha1 is not None and digest(path + ".part") != sha1:
                raise OSError("wrong checksum of " + url)
            os.replace(path + ".part", path)
            return path
        except OSError:
            if attempt == 3:
                raise
            time.sleep(2 ** attempt)
    return path


def digest(path):
    sha1 = hashlib.sha1()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            sha1.update(block)
    return sha1.hexdigest()


def allowed(rules):
    result = not rules
    for rule in rules or []:
        if "features" in rule:
            return False
        system = rule.get("os", {})
        if system.get("name", "linux") == "linux" and system.get("arch", "x86_64") == "x86_64":
            result = rule["action"] == "allow"
    return result


class Client:
    """The vanilla client."""

    def __init__(self, directory):
        self.directory = os.path.abspath(directory)
        self.process = None
        with urllib.request.urlopen(MANIFEST, timeout=60) as response:
            entry = next(version for version in json.load(response)["versions"] if version["id"] == VERSION)
        with open(download(entry["url"], os.path.join(self.directory, VERSION + ".json"), entry["sha1"]), encoding="utf-8") as handle:
            self.version = json.load(handle)
        jobs = [(self.version["downloads"]["client"]["url"], os.path.join(self.directory, "client.jar"), self.version["downloads"]["client"]["sha1"])]
        self.classpath = [jobs[0][1]]
        for library in self.version["libraries"]:
            artifact = library.get("downloads", {}).get("artifact")
            if artifact and allowed(library.get("rules")) and not re.search(r"natives-(macos|windows|linux-)", library["name"]):
                path = os.path.join(self.directory, "libraries", artifact["path"])
                self.classpath.append(path)
                jobs.append((artifact["url"], path, artifact["sha1"]))
        index = self.version["assetIndex"]
        with open(download(index["url"], os.path.join(self.directory, "assets", "indexes", index["id"] + ".json"), index["sha1"]), encoding="utf-8") as handle:
            objects = json.load(handle)["objects"]
        for name, entry in objects.items():
            # Several hundred MB of sounds that nobody would hear
            if not name.endswith(".ogg"):
                key = entry["hash"][:2] + "/" + entry["hash"]
                jobs.append(("https://resources.download.minecraft.net/" + key, os.path.join(self.directory, "assets", "objects", key), entry["hash"]))
        with concurrent.futures.ThreadPoolExecutor(16) as pool:
            list(pool.map(lambda job: download(*job), jobs))

    def start(self, graphics, log, server=None):
        game = os.path.join(self.directory, "game")
        os.makedirs(game, exist_ok=True)
        with open(os.path.join(game, "options.txt"), "w", encoding="utf-8") as handle:
            handle.writelines("%s:%s\n" % option for option in OPTIONS.items())
        java = os.path.join(os.environ["JAVA_HOME"], "bin", "java") if "JAVA_HOME" in os.environ else "java"
        backend, variables = GRAPHICS[graphics]
        command = [
            java, "-Xmx3G", "--enable-native-access=ALL-UNNAMED", "-cp", os.pathsep.join(self.classpath), self.version["mainClass"],
            "--username", PLAYER, "--version", VERSION, "--gameDir", game, "--assetsDir", os.path.join(self.directory, "assets"),
            "--assetIndex", self.version["assetIndex"]["id"], "--uuid", "00000000000000000000000000000001", "--accessToken", "0", "--versionType", "release",
            "--width", str(SIZE[0]), "--height", str(SIZE[1]), "--graphicsBackend", backend,
        ]
        if server:
            command += ["--quickPlayMultiplayer", server]
        environment = dict(os.environ, DISPLAY=DISPLAY, SDL_VIDEODRIVER="x11", **variables)
        self.process = subprocess.Popen(command, cwd=game, env=environment, stdout=log, stderr=subprocess.STDOUT)

    def stop(self):
        if self.process and self.process.poll() is None:
            self.process.terminate()
            try:
                self.process.wait(30)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()


def screen(*command):
    return subprocess.run(command, env=dict(os.environ, DISPLAY=DISPLAY), check=False, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).stdout


def start_screen():
    """Starts a virtual screen with a window manager, which gives the client the keyboard."""
    display = subprocess.Popen(["Xvfb", DISPLAY, "-screen", "0", "%dx%dx24" % SIZE, "+extension", "GLX", "-noreset"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(1)
    return [display, subprocess.Popen(["openbox"], env=dict(os.environ, DISPLAY=DISPLAY), stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)]


def picture(logs, name, quality=45):
    png = os.path.join(logs, name + ".png")
    screen("import", "-window", "root", png)
    subprocess.run(["cwebp", "-quiet", "-q", str(quality), png, "-o", os.path.join(logs, name + ".webp")], check=False)
    if os.path.exists(png):
        os.remove(png)


def react(server, logs, last, timeout):
    """Does what the plugin asks for until a line matches."""
    index = 0
    end = time.time() + timeout
    while time.time() < end:
        while index < len(server.lines):
            line = server.lines[index]
            index += 1
            shot = re.search(r"\] SHOT (\S+)", line)
            keys = re.search(r"\] INPUT (\S+)", line)
            if shot:
                picture(logs, shot.group(1))
                screen("xdotool", "key", "F3")
                time.sleep(1)
                picture(logs, shot.group(1) + "-f3", 35)
                screen("xdotool", "key", "F3")
            elif keys:
                action = keys.group(1)
                if action == "walk":
                    screen("xdotool", "keydown", "w")
                    time.sleep(1.2)
                    screen("xdotool", "keyup", "w")
                else:
                    button = "1" if action == "break" else "3"
                    screen("xdotool", "mousedown", button)
                    time.sleep(0.1)
                    screen("xdotool", "mouseup", button)
            elif re.search(last, line):
                return line
            elif re.search(PLAYER + r" lost connection|" + PLAYER + r" left the game", line):
                raise AssertionError("client left: " + line)
        time.sleep(0.05)
    raise AssertionError("no line matched %r within %d s" % (last, timeout))


def main():
    parser = argparse.ArgumentParser()
    for option in ("jar", "plugin", "work", "logs"):
        parser.add_argument("--" + option, required=True)
    arguments = parser.parse_args()
    os.makedirs(arguments.work, exist_ok=True)
    results = []
    notes = []
    helpers = []
    client = None
    server = Server(arguments.jar, os.path.join(arguments.work, "client-server"), "client-server", plugin=arguments.plugin, tall_worlds="{everest: {min-y: -64, max-y: 10239}}")
    client_log = os.path.join(arguments.logs, "vanilla-client.log")
    try:
        client = Client(os.path.join(arguments.work, "vanilla-" + VERSION))
        helpers = start_screen()
        server.start(arguments.logs)
        with open(client_log, "w", encoding="utf-8") as log:
            for visit, last in ((1, r"DONE client"), (2, r"DONE rejoin")):
                begin = time.time()
                client.start("opengl through EGL", log, "127.0.0.1:25565")
                try:
                    server.wait_for(r"CLIENT joined %d" % visit, 240)
                except AssertionError:
                    picture(arguments.logs, "client-did-not-join")
                    raise
                notes.append("vanilla client joined after %.0f s, visit %d" % (time.time() - begin, visit))
                before = len(server.lines)
                react(server, arguments.logs, last, 420)
                client.stop()
                server.wait_for(PLAYER + r" left the game", 60, before)
        for line in server.lines:
            match = re.search(r"\] (PASS|FAIL) (.*)", line)
            if match:
                results.append((match.group(2), match.group(1) == "PASS", ""))
        results.append(("no errors in the server log", not server.problems(), "; ".join(server.problems()[:5])))
        with open(client_log, encoding="utf-8", errors="replace") as log:
            errors = [line.strip() for line in log if re.search(r"Exception|/(ERROR|FATAL)\]|Ignoring heightmap|disconnect", line, re.I)]
        # The test machine has no sound card, no voice and no Minecraft account
        errors = [line for line in errors if not re.search(r"ALSA|OpenAL|SoundSystem|narrator|flite|401|authenti|authoriz|Realms|user properties|InvalidCredentials|MinecraftClientHttpException", line, re.I)]
        results.append(("no errors in the client log", not errors, "; ".join(errors[:5])))
        server.stop()
    except Exception as ex:  # pylint: disable=broad-except
        traceback.print_exc()
        results.append(("test run", False, str(ex)))
        picture(arguments.logs, "failure")
    finally:
        if client:
            client.stop()
        server.kill()
        for helper in reversed(helpers):
            helper.terminate()
            helper.wait()

    failed = [result for result in results if not result[1]]
    summary = ["### Vanilla client: %d of %d passed" % (len(results) - len(failed), len(results))]
    summary += ["- %s %s%s" % ("✅" if success else "❌", name, " (%s)" % details[:600] if details else "") for name, success, details in results]
    summary += ["", "Measured:"] + ["- " + note for note in notes]
    with open(os.path.join(arguments.logs, "client-test.summary"), "w", encoding="utf-8") as handle:
        handle.write("\n".join(summary) + "\n")
    print("\n".join(summary))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
