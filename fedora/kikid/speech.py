"""Voice — speak (piper → speech-dispatcher → espeak-ng) and listen
(record with pw-record/arecord, transcribe with whisper or an API)."""
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

from . import config


def tts_engine() -> str:
    pref = config.load().get("voice", {}).get("tts", "auto")
    if pref != "auto":
        return pref
    if shutil.which("piper"):
        return "piper"
    if shutil.which("spd-say"):
        return "spd"
    if shutil.which("espeak-ng") or shutil.which("espeak"):
        return "espeak"
    return "none"


def speak(text: str, block: bool = True) -> str:
    """Speak text aloud. Returns status string."""
    voice = config.load().get("voice", {})
    if not voice.get("enabled", True):
        return "voice is off"
    engine = tts_engine()
    if engine == "none":
        return "FAILED: no TTS — install espeak-ng or piper"
    try:
        if engine == "piper":
            model = voice.get("piper_voice") or ""
            cmd = ["piper", "--output-raw"]
            if model:
                cmd += ["--model", model]
            proc = subprocess.run(cmd, input=text.encode(), capture_output=True, timeout=60)
            raw = Path(tempfile.gettempdir()) / "kiki-tts.raw"
            raw.write_bytes(proc.stdout)
            player = "aplay" if shutil.which("aplay") else "pw-play"
            subprocess.run([player, "-q", "-f", "S16_LE", "-r", "22050", "-c", "1", str(raw)],
                           timeout=60, check=True)
        elif engine == "spd":
            rate = voice.get("rate", 175)
            speed = max(-100, min(100, int((rate - 175) * 0.8)))
            subprocess.run(["spd-say", "-w", "-r", str(speed), "--", text],
                           timeout=120, check=True)
        else:
            binary = "espeak-ng" if shutil.which("espeak-ng") else "espeak"
            subprocess.run([binary, "-s", str(voice.get("rate", 175)), "--", text],
                           timeout=120, check=True)
        return "spoken"
    except Exception as err:
        return f"FAILED: {err}"


def record_seconds(seconds: int = 6) -> str:
    """Record mic audio to a wav file; returns its path."""
    wav = Path(tempfile.gettempdir()) / "kiki-mic.wav"
    try:
        wav.unlink()
    except OSError:
        pass
    if shutil.which("pw-record"):  # PipeWire — always on modern Fedora
        proc = subprocess.Popen(["pw-record", "--rate", "16000", "--channels", "1", str(wav)])
        try:
            proc.wait(timeout=seconds)
        except subprocess.TimeoutExpired:
            proc.terminate()
            try:
                proc.wait(timeout=3)
            except subprocess.TimeoutExpired:
                proc.kill()
    elif shutil.which("arecord"):
        subprocess.run(["arecord", "-q", "-f", "S16_LE", "-r", "16000", "-c", "1",
                        "-d", str(seconds), str(wav)], timeout=seconds + 10)
    if wav.exists() and wav.stat().st_size > 1000:
        return str(wav)
    return ""


def transcribe_file(wav_path: str) -> str:
    stt = config.load().get("stt", {})
    backend = stt.get("backend", "auto")
    binary = stt.get("whisper_bin", "whisper")
    if backend in ("auto", "whisper") and shutil.which(binary):
        try:
            out = subprocess.run(
                [binary, wav_path, "--output_format", "txt",
                 "--output_dir", tempfile.gettempdir()],
                capture_output=True, text=True, timeout=300)
            txt = Path(tempfile.gettempdir()) / (Path(wav_path).stem + ".txt")
            if txt.exists():
                return txt.read_text().strip()
            return (out.stdout or "").strip()
        except Exception:
            pass
    if backend in ("auto", "api"):
        try:
            from . import engines
            return engines.transcribe(wav_path)
        except Exception:
            pass
    return ""
