"""Order Desk voice service: local speech-to-text and text-to-speech for the phone assistant.

Runs on 127.0.0.1 only; Order Desk calls it and passes audio through, so a browser never talks to it directly.
Audio is processed in memory and never written to disk.

  POST /stt?language=en   body: recorded audio (wav, webm, ogg...)   header X-Vocabulary: words to expect (URL-encoded)
                          -> {"text": "...", "logprob": -0.21, "noSpeech": 0.01, "language": "en", "millis": 412}
  POST /tts               body: {"text": "...", "voice": "af_heart", "speed": 1.0}  -> audio/wav
  GET  /voices            -> the voices installed
  GET  /health            -> {"ok": true, ...}

Copied from ResolveDesk's voice service. Speech recognition is Whisper (faster-whisper) on the Apple GPU when it can;
speech is Kokoro. English only for now: small.en is an English model. Other languages need a multilingual Whisper
model and voices for them (see docs/06, question 8).
"""
import io
import json
import os
import shutil
import subprocess
import sys
import time
import urllib.parse
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Lock

import numpy as np
from faster_whisper import WhisperModel
from kokoro_onnx import Kokoro

HERE = os.path.dirname(os.path.abspath(__file__))
PORT = int(os.environ.get("VOICE_PORT", "8587"))
WHISPER = os.environ.get("WHISPER_MODEL", "small.en")
DEVICE = os.environ.get("WHISPER_DEVICE", "mps")
KOKORO_MODEL = os.path.join(HERE, "models", "kokoro", "kokoro-v1.0.onnx")
KOKORO_VOICES = os.path.join(HERE, "models", "kokoro", "voices-v1.0.bin")
DEFAULT_VOICE = os.environ.get("DEFAULT_VOICE", "af_heart")
CATALOGUE = {
    "af_heart": ("Heart", "en-us", "female"), "af_bella": ("Bella", "en-us", "female"), "af_nicole": ("Nicole", "en-us", "female"),
    "af_sarah": ("Sarah", "en-us", "female"), "am_michael": ("Michael", "en-us", "male"), "am_adam": ("Adam", "en-us", "male"),
    "bf_emma": ("Emma", "en-gb", "female"), "bf_isabella": ("Isabella", "en-gb", "female"),
    "bm_george": ("George", "en-gb", "male"), "bm_lewis": ("Lewis", "en-gb", "male"),
}
MAX_AUDIO = 10 * 1024 * 1024
MAX_TEXT = 2000

print(f"Loading Whisper {WHISPER} and Kokoro...", flush=True)
try:
    stt = WhisperModel(WHISPER, device=DEVICE, compute_type="float16" if DEVICE == "mps" else "int8",
                       download_root=os.path.join(HERE, "models", "whisper"))
except Exception as e:  # the Metal backend is experimental in CTranslate2
    print(f"{DEVICE} unavailable ({e}); using the CPU", flush=True)
    DEVICE = "cpu"
    stt = WhisperModel(WHISPER, device="cpu", compute_type="int8", download_root=os.path.join(HERE, "models", "whisper"))
kokoro = Kokoro(KOKORO_MODEL, KOKORO_VOICES)
stt_lock, tts_lock = Lock(), Lock()
FFMPEG = shutil.which("ffmpeg") or "/opt/homebrew/bin/ffmpeg"
ENGLISH_ONLY = WHISPER.endswith(".en")


def decode(audio: bytes) -> np.ndarray:
    """Any container a browser records to 16 kHz mono float samples, in memory."""
    out = subprocess.run([FFMPEG, "-nostdin", "-loglevel", "error", "-i", "pipe:0", "-f", "f32le", "-ac", "1",
                          "-ar", "16000", "pipe:1"], input=audio, capture_output=True, check=True, timeout=30)
    return np.frombuffer(out.stdout, dtype=np.float32)


def transcribe(audio: bytes, language: str, vocabulary: str):
    samples = decode(audio)
    lang = "en" if ENGLISH_ONLY else (language or None)
    with stt_lock:
        # One pass at temperature 0: no re-decoding at higher temperatures when unsure, which can take seconds. The
        # caller of this service decides what to do with a low-confidence result.
        segments, info = stt.transcribe(samples, language=lang, beam_size=1, vad_filter=True, temperature=0.0,
                                        initial_prompt=vocabulary or None, condition_on_previous_text=False)
        segments = list(segments)
    text = " ".join(s.text.strip() for s in segments).strip()
    if not segments:
        return text, None, 1.0, lang or "en"
    weight = sum(max(1, s.end - s.start) for s in segments)
    logprob = sum(s.avg_logprob * max(1, s.end - s.start) for s in segments) / weight
    no_speech = max(s.no_speech_prob for s in segments)
    return text, round(logprob, 3), round(no_speech, 3), info.language if info else (lang or "en")


def speak(text: str, voice: str = DEFAULT_VOICE, speed: float = 1.0) -> bytes:
    if voice not in CATALOGUE:
        voice = DEFAULT_VOICE
    buf = io.BytesIO()
    with tts_lock, wave.open(buf, "wb") as wf:
        samples, rate = kokoro.create(text, voice=voice, speed=max(0.7, min(1.4, speed)), lang=CATALOGUE[voice][1])
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(rate)
        wf.writeframes((np.clip(samples, -1, 1) * 32767).astype(np.int16).tobytes())
    return buf.getvalue()


# Warm both models so the first caller doesn't wait for them.
transcribe(speak("Hi, can I get two chicken tikka and a garlic naan?"), "en", "")
print(f"Voice service ready on 127.0.0.1:{PORT}", flush=True)


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):  # one line per request, without the audio
        sys.stdout.write("%s %s\n" % (self.command, self.path.split("?")[0]))

    def _json(self, code, body):
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _body(self, limit):
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > limit:
            return None
        return self.rfile.read(length)

    def do_GET(self):
        if self.path == "/health":
            self._json(200, {"ok": True, "stt": WHISPER, "device": DEVICE, "defaultVoice": DEFAULT_VOICE, "englishOnly": ENGLISH_ONLY})
        elif self.path == "/voices":
            self._json(200, [{"id": v, "name": n, "accent": a, "gender": g} for v, (n, a, g) in CATALOGUE.items()])
        else:
            self._json(404, {"error": "not found"})

    def do_POST(self):
        started = time.time()
        path, _, query = self.path.partition("?")
        if path == "/stt":
            audio = self._body(MAX_AUDIO)
            if audio is None:
                return self._json(400, {"error": "No audio, or more than 10 MB."})
            params = urllib.parse.parse_qs(query)
            language = (params.get("language") or ["en"])[0][:8]
            vocabulary = urllib.parse.unquote_plus(self.headers.get("X-Vocabulary") or "")[:1000]
            try:
                text, logprob, no_speech, lang = transcribe(audio, language, vocabulary)
            except Exception as e:  # undecodable audio
                return self._json(400, {"error": f"Couldn't read the audio: {e.__class__.__name__}"})
            return self._json(200, {"text": text, "logprob": logprob, "noSpeech": no_speech, "language": lang,
                                    "millis": int((time.time() - started) * 1000)})
        if path == "/tts":
            raw = self._body(64 * 1024)
            try:
                req = json.loads(raw or b"{}")
                text = (req.get("text") or "").strip()[:MAX_TEXT]
                voice = str(req.get("voice") or DEFAULT_VOICE)
                speed = float(req.get("speed") or 1.0)
            except (ValueError, TypeError):
                text, voice, speed = "", DEFAULT_VOICE, 1.0
            if not text:
                return self._json(400, {"error": "No text."})
            wav = speak(text, voice, speed)
            self.send_response(200)
            self.send_header("Content-Type", "audio/wav")
            self.send_header("Content-Length", str(len(wav)))
            self.send_header("X-Millis", str(int((time.time() - started) * 1000)))
            self.end_headers()
            self.wfile.write(wav)
            return
        self._json(404, {"error": "not found"})


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
