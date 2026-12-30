"""Explicit AI and audio adapters. No hardware access, credentials, or downloads."""
from __future__ import annotations

import array
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import uuid
import wave

ROOT = Path(__file__).resolve().parent
BUILD = ROOT / ".build"
MODEL = Path.home() / ".cache" / "whisper" / "base.en.pt"
SAMPLE_RATE = 16_000
MAX_SECONDS = 20
MAX_PCM = SAMPLE_RATE * MAX_SECONDS * 2
MAX_PROMPT = 800
MAX_ANSWER = 6000


class Problem(Exception):
    def __init__(self, message, status=400):
        super().__init__(message)
        self.status = status


def text_field(value, limit=MAX_PROMPT):
    if not isinstance(value, str) or not value.strip() or len(value) > limit:
        raise Problem(f"Enter between 1 and {limit} characters.")
    try:
        value.encode("utf-8")
    except UnicodeEncodeError:
        raise Problem("Please remove invalid characters.") from None
    if "\x00" in value:
        raise Problem("Please remove invalid characters.")
    return value.strip()


def valid_id(value):
    try:
        return isinstance(value, str) and str(uuid.UUID(value, version=4)) == value
    except ValueError:
        return False


def run(args, data=b"", timeout=30):
    """Never inherit terminal input or forward raw stderr into the browser."""
    try:
        return subprocess.run(args, input=data, stdout=subprocess.PIPE,
                              stderr=subprocess.DEVNULL, timeout=timeout, check=False)
    except subprocess.TimeoutExpired:
        raise Problem("The request timed out.", 504) from None
    except OSError:
        raise Problem("A required program is unavailable on the host.", 503) from None


class Muse:
    """Personal Muse, using Meta's official paired gadget command only."""
    def __init__(self, ssh_host=None, local=False):
        if ssh_host and not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}", ssh_host):
            raise ValueError("Choose a simple host alias from your SSH configuration.")
        if ssh_host and local:
            raise ValueError("Select just one Muse connection.")
        self.prefix = None
        if ssh_host:
            self.prefix = ["/usr/bin/ssh", "-T", "-o", "BatchMode=yes",
                           "-o", "StrictHostKeyChecking=yes", "-o", "ConnectTimeout=6",
                           "-o", "ClearAllForwardings=yes", "-o", "ForwardAgent=no",
                           "-o", "ForwardX11=no", ssh_host, "musegadget"]
        elif local:
            executable = shutil.which("musegadget")
            if not executable:
                raise ValueError("The paired Muse Gadget client is missing on this host.")
            self.prefix = [executable]
        self._lock = threading.Lock()

    @property
    def direct(self):
        return self.prefix is not None

    def ask(self, session, prompt):
        if not self.direct:
            raise Problem("Use the Mac handoff to ask your Muse.", 409)
        if not valid_id(session):
            raise Problem("Start a new chat.")
        prompt = text_field(prompt)
        if not self._lock.acquire(blocking=False):
            raise Problem("Muse is already answering a question.", 409)
        try:
            # SSH sees only fixed words and a canonical UUID. All free text is stdin.
            args = self.prefix + ["send-user-msg", "--session-id", session, "--wait", "60", "-"]
            try:
                result = run(args, prompt.encode(), timeout=100)
            except Problem:
                raise Problem("No confirmation. Check your Muse side chat before sending again.", 502) from None
        finally:
            self._lock.release()
        answer = result.stdout.decode("utf-8", "replace").strip()
        if result.returncode == 3 and answer:
            return {"answer": answer[:MAX_ANSWER], "partial": True}
        if result.returncode or not answer:
            raise Problem("No complete reply. Check the Muse side chat before sending again.", 502)
        return {"answer": answer[:MAX_ANSWER], "partial": len(answer) > MAX_ANSWER}


def prepare_apple():
    """Build the included Swift helper from local sources, if supported."""
    if sys.platform != "darwin" or not shutil.which("xcrun"):
        return None
    helper = BUILD / "assistant"
    source = ROOT / "assistant.swift"
    try:
        if not helper.is_file() or helper.stat().st_mtime_ns < source.stat().st_mtime_ns:
            BUILD.mkdir(exist_ok=True)
            with tempfile.TemporaryDirectory(dir=BUILD) as folder:
                temp = Path(folder) / "assistant"
                result = run(["/usr/bin/xcrun", "swiftc", "-parse-as-library",
                              str(source), "-o", str(temp)], timeout=75)
                if result.returncode:
                    return None
                temp.replace(helper)
        return helper if run([str(helper), "--check"], timeout=12).returncode == 0 else None
    except (OSError, Problem):
        return None


def local_answer(helper, prompt, history):
    if not helper:
        raise Problem("The on-device model is unavailable.", 503)
    if not isinstance(history, list) or len(history) > 3:
        raise Problem("Start a new chat.")
    turns = []
    for item in history:
        if not isinstance(item, dict):
            raise Problem("Invalid previous message.")
        turns.append({"question": text_field(item.get("question"))[:320],
                      "answer": text_field(item.get("answer"), MAX_ANSWER)[:480]})
    data = json.dumps({"prompt": text_field(prompt), "history": turns}).encode()
    out = run([str(helper)], data, timeout=60)
    if out.returncode == 3:
        raise Problem("This conversation is too long. Start a new chat.", 422)
    answer = out.stdout.decode("utf-8", "replace").strip()
    if out.returncode or not answer:
        raise Problem("The Mac model could not answer. Try a shorter or different question.", 422)
    return {"answer": answer[:MAX_ANSWER], "partial": len(answer) > MAX_ANSWER}


def can_listen():
    return bool(shutil.which("whisper") and MODEL.is_file() and shutil.which("ffmpeg"))


def spoken_words(segments):
    """Whisper invents text for room noise, often one phrase over and over. Keep only what it believes was speech.

    On the Echo, noise scored 0.57 to 0.68 or repeated heavily. Quiet speech over that noise scored 0.04 at most.
    """
    heard = [s["text"] for s in segments if s["no_speech_prob"] < 0.5 and s["compression_ratio"] <= 2.4]
    return " ".join("".join(heard).split())


def transcribe(pcm):
    if not can_listen():
        raise Problem("Whisper or its local English model is unavailable. Type instead.", 503)
    if not 6400 <= len(pcm) <= MAX_PCM or len(pcm) % 2:
        raise Problem("Speak for up to 20 seconds, then tap Done.")
    samples = array.array("h", pcm)
    if sys.byteorder != "little":
        samples.byteswap()
    if sum(abs(s) >= 200 for s in samples) < 300:
        raise Problem("No speech detected. Try again or type your question.", 422)
    # Convert only raw PCM from the page. Whisper gets a fixed local file, no URLs.
    with tempfile.TemporaryDirectory(prefix="desk-audio-") as tmp:
        path = Path(tmp) / "turn.wav"
        with wave.open(str(path), "wb") as audio:
            audio.setparams((1, 2, SAMPLE_RATE, 0, "NONE", ""))
            audio.writeframes(pcm)
        out = run([shutil.which("whisper"), str(path), "--model", str(MODEL),
                   "--output_dir", tmp, "--output_format", "json", "--language", "en",
                   "--fp16", "False", "--device", "cpu", "--verbose", "False",
                   "--threads", "4", "--temperature_increment_on_fallback", "None",
                   "--condition_on_previous_text", "False"], timeout=50)
        transcript = path.with_suffix(".json")
        if out.returncode or not transcript.is_file():
            raise Problem("Local transcription failed. Type your question instead.", 502)
        words = spoken_words(json.loads(transcript.read_text(encoding="utf-8")).get("segments", []))
    if not words:
        raise Problem("I couldn’t hear a question. Please try again.", 422)
    if len(words) > MAX_PROMPT:
        raise Problem("That was a little long. Please try a shorter question.", 422)
    return words


def speak(value):
    if not Path("/usr/bin/say").is_file():
        raise Problem("Speech playback is unavailable on this host.", 503)
    # Square brackets are speech-control markup in the macOS synthesizer.
    plain = re.sub(r"[\[\]*#_<>]+", " ", text_field(value, MAX_ANSWER))
    plain = " ".join(plain.split())
    if not plain:
        raise Problem("No readable words.")
    with tempfile.TemporaryDirectory(prefix="desk-voice-") as tmp:
        dest = Path(tmp) / "voice.wav"
        result = run(["/usr/bin/say", "-v", "Samantha", "--file-format=WAVE",
                      "--data-format=LEI16@16000", "-o", str(dest), "-f", "-"],
                     plain.encode(), timeout=30)
        if result.returncode or not dest.is_file() or dest.stat().st_size < 46:
            raise Problem("Could not prepare the spoken reply.", 502)
        return dest.read_bytes()
