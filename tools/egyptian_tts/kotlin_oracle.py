#!/usr/bin/env python3
"""Run the REAL Kotlin Egyptian frontend from Python, for differential tests.

The three pure-Kotlin source files from app/src/main are compiled with a Kotlin compiler found on
this machine (the Gradle distribution bundles kotlin-compiler-embeddable). The compiled classes
are cached, and a small harness (kotlin_oracle/DiffHarness.kt, test code only) answers requests
over stdin/stdout. No Android code is modified or built.

If no Kotlin compiler is available, `KotlinFrontend.available()` is False and the differential tests
skip. They do not pass silently: the skip reason is reported by the tests.
"""
from __future__ import annotations

import base64
import glob
import hashlib
import os
import shutil
import subprocess
from pathlib import Path
from typing import Optional

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
SOURCE_DIR = REPO / "app/src/main/java/com/drak/ai/voice/egyptian"
KOTLIN_SOURCES = [
    SOURCE_DIR / "EgyptianSymbolInventory.kt",
    SOURCE_DIR / "EgyptianTextFrontend.kt",
    SOURCE_DIR / "EgyptianSpeechPipeline.kt",
]
HARNESS = HERE / "kotlin_oracle" / "DiffHarness.kt"
COMPILER_JARS = [
    "kotlin-compiler-embeddable-*.jar",
    "kotlin-stdlib-*.jar",
    "kotlin-script-runtime-*.jar",
    "kotlin-reflect-*.jar",
    "kotlin-daemon-embeddable-*.jar",
    "trove4j-*.jar",
    "kotlinx-coroutines-core-jvm-*.jar",
    "annotations-*.jar",
]


def _find(pattern_list: list[str]) -> list[str]:
    roots = [os.environ.get("KOTLIN_LIB_DIR", "")] + glob.glob("/opt/gradle-*/lib")
    found: list[str] = []
    for pattern in pattern_list:
        matches: list[str] = []
        for root in roots:
            if root:
                matches += sorted(glob.glob(os.path.join(root, pattern)))
        if not matches:
            return []
        found.append(matches[-1])
    return found


def _b(value: str) -> str:
    return base64.urlsafe_b64encode(value.encode("utf-8")).decode("ascii").rstrip("=")


def _u(value: str) -> str:
    if value == "-":
        return "\x00NULL"
    if value == "":
        return ""
    padded = value + "=" * (-len(value) % 4)
    return base64.urlsafe_b64decode(padded.encode("ascii")).decode("utf-8")


class KotlinFrontend:
    """One long-running Kotlin process. Use as a context manager, or call close()."""

    def __init__(self, cache_dir: Optional[Path] = None) -> None:
        self._proc: Optional[subprocess.Popen] = None
        self._cache = cache_dir or Path(os.environ.get("KOTLIN_ORACLE_CACHE", Path.home() / ".cache" / "drak-kotlin-oracle"))
        self.classpath = self._build()

    @staticmethod
    def unavailable_reason() -> Optional[str]:
        if shutil.which("java") is None:
            return "java runtime not found"
        if not _find(COMPILER_JARS):
            return "no Kotlin compiler jars found (set KOTLIN_LIB_DIR or install Gradle)"
        return None

    @classmethod
    def available(cls) -> bool:
        return cls.unavailable_reason() is None

    def _build(self) -> str:
        reason = self.unavailable_reason()
        if reason:
            raise RuntimeError(reason)
        compiler_jars = _find(COMPILER_JARS)
        stdlib = _find(["kotlin-stdlib-*.jar"])[0]
        digest = hashlib.sha256()
        for path in KOTLIN_SOURCES + [HARNESS]:
            digest.update(path.read_bytes())
        digest.update(stdlib.encode())
        out = self._cache / digest.hexdigest()[:16]
        marker = out / "BUILD_OK"
        if not marker.exists():
            shutil.rmtree(out, ignore_errors=True)
            out.mkdir(parents=True)
            cp = ":".join(compiler_jars)
            cmd = ["java", "-cp", cp, "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect",
                   "-classpath", stdlib, "-d", str(out)]
            cmd += [str(p) for p in KOTLIN_SOURCES] + [str(HARNESS)]
            result = subprocess.run(cmd, capture_output=True, text=True, check=False)
            if result.returncode != 0 or not (out / "DiffHarnessKt.class").exists():
                raise RuntimeError("Kotlin compile failed:\n" + result.stdout[-2000:] + result.stderr[-2000:])
            marker.write_text("ok\n", encoding="utf-8")
        self._stdlib = stdlib
        return f"{out}:{stdlib}"

    def _ensure(self) -> subprocess.Popen:
        if self._proc is None or self._proc.poll() is not None:
            self._proc = subprocess.Popen(
                ["java", "-cp", self.classpath, "DiffHarnessKt"],
                stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8",
                env={**os.environ, "JAVA_TOOL_OPTIONS": ""},
            )
        return self._proc

    def _ask(self, *fields: str) -> list[str]:
        proc = self._ensure()
        assert proc.stdin is not None and proc.stdout is not None
        proc.stdin.write("\t".join(fields) + "\n")
        proc.stdin.flush()
        line = proc.stdout.readline()
        if not line:
            raise RuntimeError("Kotlin harness exited")
        return line.rstrip("\n").split("\t")

    def close(self) -> None:
        proc = self._proc
        self._proc = None
        if proc is None:
            return
        if proc.stdin is not None and not proc.stdin.closed:
            proc.stdin.close()
        if proc.stdout is not None:
            proc.stdout.close()
        proc.wait(timeout=30)

    def __enter__(self) -> "KotlinFrontend":
        return self

    def __exit__(self, *exc: object) -> None:
        self.close()

    # --- requests -------------------------------------------------------------------------------

    def normalize(self, text: str) -> str:
        reply = self._ask("NORM", _b(text))
        self._raise_if_error(reply)
        return _u(reply[1])

    def split_phrases(self, text: str) -> list[tuple[str, Optional[str]]]:
        reply = self._ask("SPLIT", _b(text))
        self._raise_if_error(reply)
        if len(reply) < 2 or reply[1] == "":
            return []
        result = []
        for item in reply[1].split(";"):
            phrase_b, punct_b = item.split("^")
            result.append((_u(phrase_b), None if punct_b == "-" else _u(punct_b)))
        return result

    def runs(self, phrase: str) -> list[tuple[str, str, Optional[tuple[str, str]]]]:
        reply = self._ask("RUNS", _b(phrase))
        self._raise_if_error(reply)
        if len(reply) < 2 or reply[1] == "":
            return []
        result = []
        for item in reply[1].split(","):
            kind, text_b, prefix_b, article_b = item.split("~")
            article = None if prefix_b == "-" else (_u(prefix_b), _u(article_b))
            result.append(("ar" if kind == "ar" else "en", _u(text_b), article))
        return result

    def tokenize_ipa(self, ipa: str) -> list[list[tuple[str, int]]]:
        reply = self._ask("IPA", _b(ipa))
        self._raise_if_error(reply)
        if len(reply) < 2 or reply[1] == "":
            return []
        words = []
        for word in reply[1].split(";"):
            phones = []
            for phone in word.split(","):
                symbol_b, stress = phone.rsplit("@", 1)
                phones.append((_u(symbol_b), int(stress)))
            words.append(phones)
        return words

    def prepare(self, text: str, ipa_runs: Optional[list[str]] = None) -> tuple:
        fields = ["PREP", _b(text)]
        if ipa_runs is not None:
            fields.append("|".join("x" + _b(r) for r in ipa_runs))
        reply = self._ask(*fields)
        self._raise_if_error(reply)
        if reply[0] == "UNSUP":
            return ("unsupported", _u(reply[1]))
        symbols = [_u(s) for s in reply[1].split(",")] if reply[1] else []
        ids = [int(x) for x in reply[2].split(",")] if reply[2] else []
        stress = [int(x) for x in reply[3].split(",")] if reply[3] else []
        optional = [x == "1" for x in reply[4].split(",")] if reply[4] else []
        unknown = [_u(x) for x in reply[5].split(",")] if len(reply) > 5 and reply[5] else []
        return ("ready", symbols, ids, stress, optional, unknown)

    @staticmethod
    def _raise_if_error(reply: list[str]) -> None:
        if reply[0] == "ERR":
            raise KotlinError(reply[1] if len(reply) > 1 else "unknown")


class KotlinError(RuntimeError):
    """The Kotlin code threw. `.kind` is the Kotlin exception class name."""

    def __init__(self, kind: str) -> None:
        super().__init__(kind)
        self.kind = kind


if __name__ == "__main__":
    import sys

    reason = KotlinFrontend.unavailable_reason()
    if reason:
        print("unavailable:", reason)
        sys.exit(1)
    with KotlinFrontend() as k:
        print(k.normalize(sys.argv[1] if len(sys.argv) > 1 else "عايز أروح"))
