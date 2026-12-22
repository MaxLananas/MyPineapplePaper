"""Starts and controls a server for the tests in this directory."""
import os
import re
import subprocess
import threading
import time


class Server:
    """A server process that is controlled through its console."""

    def __init__(self, jar, directory, name, plugin=None, tall_worlds="{}", memory="2G", properties=None):
        self.jar = os.path.abspath(jar)
        self.directory = os.path.abspath(directory)
        self.name = name
        self.memory = memory
        self.lines = []
        self.process = None
        os.makedirs(os.path.join(self.directory, "plugins"), exist_ok=True)
        os.makedirs(os.path.join(self.directory, "config"), exist_ok=True)
        with open(os.path.join(self.directory, "eula.txt"), "w", encoding="utf-8") as handle:
            handle.write("eula=true\n")
        self.configure(tall_worlds)
        settings = {
            "online-mode": "false",
            "white-list": "false",
            "level-seed": "pineapple",
            "view-distance": "8",
            "simulation-distance": "6",
            "spawn-protection": "0",
            "pause-when-empty-seconds": "-1",
            "allow-flight": "true",
            "difficulty": "easy",
            "spawn-monsters": "false",
        }
        settings.update(properties or {})
        path = os.path.join(self.directory, "server.properties")
        if not os.path.exists(path):
            with open(path, "w", encoding="utf-8") as handle:
                handle.writelines("%s=%s\n" % entry for entry in settings.items())
        if plugin:
            target = os.path.join(self.directory, "plugins", "HeightTests.jar")
            with open(plugin, "rb") as source, open(target, "wb") as handle:
                handle.write(source.read())

    def configure(self, tall_worlds, extra=""):
        with open(os.path.join(self.directory, "config", "mypineapplepaper.yml"), "w", encoding="utf-8") as handle:
            handle.write("tall-worlds: %s\n%s" % (tall_worlds, extra))

    def start(self, log_directory, timeout=300):
        """Starts the server and returns the seconds until it was done."""
        begin = time.time()
        self.lines = []
        java = os.path.join(os.environ["JAVA_HOME"], "bin", "java") if "JAVA_HOME" in os.environ else "java"
        self.process = subprocess.Popen(
            [java, "-Xms512M", "-Xmx" + self.memory, "-jar", self.jar, "--nogui"],
            cwd=self.directory, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace",
        )
        log = open(os.path.join(log_directory, self.name + ".log"), "a", encoding="utf-8")

        def read():
            for line in self.process.stdout:
                line = re.sub(r"\x1b\[[0-9;]*[A-Za-z]", "", line.rstrip("\n"))
                self.lines.append(line)
                log.write(line + "\n")
                log.flush()
            log.close()

        threading.Thread(target=read, daemon=True).start()
        self.wait_for(r"Done \(", timeout)
        return time.time() - begin

    def wait_for(self, pattern, timeout=120, start=0):
        """Waits until a line matches, and returns the match and the index after it."""
        expression = re.compile(pattern)
        end = time.time() + timeout
        index = start
        while True:
            while index < len(self.lines):
                match = expression.search(self.lines[index])
                index += 1
                if match:
                    return match, index
            if self.process.poll() is not None:
                time.sleep(0.5)
                if index >= len(self.lines):
                    raise AssertionError("%s: server stopped with code %s before %r" % (self.name, self.process.returncode, pattern))
            elif time.time() > end:
                raise AssertionError("%s: no line matched %r within %d s" % (self.name, pattern, timeout))
            else:
                time.sleep(0.1)

    def command(self, text):
        """Types into the console, and returns the number of lines there were before."""
        before = len(self.lines)
        self.process.stdin.write(text + "\n")
        self.process.stdin.flush()
        return before

    def resident_megabytes(self):
        with open("/proc/%d/status" % self.process.pid, encoding="ascii") as handle:
            return int(re.search(r"VmRSS:\s+(\d+)", handle.read()).group(1)) // 1024

    def histogram(self, count=24):
        """The classes that use most of the heap."""
        jcmd = os.path.join(os.environ["JAVA_HOME"], "bin", "jcmd") if "JAVA_HOME" in os.environ else "jcmd"
        text = subprocess.run([jcmd, str(self.process.pid), "GC.class_histogram"], check=False, stdout=subprocess.PIPE, text=True).stdout
        return "\n".join(line[:110] for line in text.splitlines()[1:count + 3])

    def stop(self, timeout=120):
        """Stops the server like an administrator would, and returns the seconds it took."""
        begin = time.time()
        self.command("stop")
        code = self.process.wait(timeout)
        if code != 0:
            raise AssertionError("%s: server stopped with code %d" % (self.name, code))
        return time.time() - begin

    def kill(self):
        if self.process and self.process.poll() is None:
            self.process.kill()
            self.process.wait()

    def problems(self):
        """Lines that should not be in the log of a healthy server."""
        pattern = re.compile(r"/ERROR\]|/FATAL\]|Exception|moved wrongly|moved too quickly|Can't keep up")
        return [line for line in self.lines if pattern.search(line) and "HeightTests" not in line]
