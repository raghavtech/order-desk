"""Order Desk voice service: local speech-to-text and text-to-speech for the phone assistant.

Runs on 127.0.0.1 only; Order Desk calls it and passes audio through, so a browser never talks to it directly.
Audio is processed in memory and never written to disk.

  POST /stt?language=te&languages=en,te,ta   body: recorded audio (wav, webm, ogg...)
                          header X-Vocabulary: words to expect (URL-encoded)
                          -> {"text": "...", "logprob": -0.21, "noSpeech": 0.01, "language": "te", "millis": 412}
       language is the call's current language; languages are the ones the shop has enabled. With more than one, the
       spoken language is detected and returned, and the call can switch to it.
  POST /tts               body: {"text": "...", "voice": "af_heart", "speed": 1.0}  -> audio/wav
  GET  /voices            -> the voices installed, with their language
  GET  /health            -> {"ok": true, "languages": [...], ...}

Copied from ResolveDesk's voice service and extended for Indian languages:
- Speech recognition is Whisper (faster-whisper) on the Apple GPU when it can. English uses small.en; Telugu and Tamil
  use Whisper small models fine-tuned for each language (vasista22, Apache-2.0), converted to CTranslate2 into
  models/whisper/whisper-<language>-small-ct2 (see voice.sh). A language whose model is missing isn't offered.
- The spoken language is detected with SpeechBrain's VoxLingua107 ECAPA model (Apache-2.0), limited to the enabled
  languages. Whisper's own detection confused Telugu with Tamil. Without speechbrain installed, calls stay in the
  language they started in.
- Speech is Kokoro for English and Piper for Telugu and Tamil (models/piper/*.onnx).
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
MODELS = os.path.join(HERE, "models")
PORT = int(os.environ.get("VOICE_PORT", "8587"))
WHISPER = os.environ.get("WHISPER_MODEL", "small.en")
DEVICE = os.environ.get("WHISPER_DEVICE", "mps")
KOKORO_MODEL = os.path.join(MODELS, "kokoro", "kokoro-v1.0.onnx")
KOKORO_VOICES = os.path.join(MODELS, "kokoro", "voices-v1.0.bin")
DEFAULT_VOICE = os.environ.get("DEFAULT_VOICE", "af_heart")
# Kokoro voices: id -> (name, accent, gender). All English.
CATALOGUE = {
    "af_heart": ("Heart", "en-us", "female"), "af_bella": ("Bella", "en-us", "female"), "af_nicole": ("Nicole", "en-us", "female"),
    "af_sarah": ("Sarah", "en-us", "female"), "am_michael": ("Michael", "en-us", "male"), "am_adam": ("Adam", "en-us", "male"),
    "bf_emma": ("Emma", "en-gb", "female"), "bf_isabella": ("Isabella", "en-gb", "female"),
    "bm_george": ("George", "en-gb", "male"), "bm_lewis": ("Lewis", "en-gb", "male"),
}
# Piper voices for the other languages: file name -> (name, gender, licence of the voice's training data).
PIPER_CATALOGUE = {
    "te_IN-maya-medium": ("Maya", "female", "IIT Madras Indic TTS licence"),
    "te_IN-padmavathi-medium": ("Padmavathi", "female", "CC-BY-4.0"),
    "te_IN-venkatesh-medium": ("Venkatesh", "male", "CC-BY-4.0"),
    "ta_IN-rasa_male-medium": ("Rasa (male)", "male", "CC-BY-4.0"),
    "ta_IN-rasa_female-medium": ("Rasa (female)", "female", "CC-BY-4.0"),
    "ta_IN-google-medium": ("Google", "mixed", "CC-BY-SA-4.0"),
}
# Fine-tuned recognisers per language, by folder under models/whisper.
LANGUAGE_MODELS = {"te": "whisper-telugu-small-ct2", "ta": "whisper-tamil-small-ct2"}
MAX_AUDIO = 10 * 1024 * 1024
MAX_TEXT = 2000


def load_whisper(name):
    global DEVICE
    path = name if not name.endswith("-ct2") else os.path.join(MODELS, "whisper", name)
    try:
        return WhisperModel(path, device=DEVICE, compute_type="float16" if DEVICE == "mps" else "int8",
                            download_root=os.path.join(MODELS, "whisper"))
    except Exception as e:  # the Metal backend is experimental in CTranslate2
        if DEVICE == "cpu":
            raise
        print(f"{DEVICE} unavailable ({e}); using the CPU", flush=True)
        DEVICE = "cpu"
        return WhisperModel(path, device="cpu", compute_type="int8", download_root=os.path.join(MODELS, "whisper"))


print(f"Loading Whisper {WHISPER} and Kokoro...", flush=True)
stt = {"en": load_whisper(WHISPER)}
for code, folder in LANGUAGE_MODELS.items():
    if os.path.isfile(os.path.join(MODELS, "whisper", folder, "model.bin")):
        print(f"Loading {folder}...", flush=True)
        stt[code] = load_whisper(folder)
ENGLISH_ONLY = WHISPER.endswith(".en")
kokoro = Kokoro(KOKORO_MODEL, KOKORO_VOICES)

piper = {}
try:
    from piper import PiperVoice
    for vid in PIPER_CATALOGUE:
        f = os.path.join(MODELS, "piper", vid + ".onnx")
        if os.path.isfile(f):
            piper[vid] = PiperVoice.load(f)
except ImportError:
    print("Piper isn't installed: no Telugu or Tamil voices", flush=True)

lid = None
try:
    import torch
    from speechbrain.inference.classifiers import EncoderClassifier
    print("Loading language identification...", flush=True)
    lid = EncoderClassifier.from_hparams(source="speechbrain/lang-id-voxlingua107-ecapa",
                                         savedir=os.path.join(MODELS, "voxlingua107"), run_opts={"device": "cpu"})
    _labels = lid.hparams.label_encoder
    LID_INDEX = {code: _labels.encode_label(next(x for x in _labels.lab2ind if x.startswith(code + ":"))) for code in stt}
except ImportError:
    print("speechbrain isn't installed: the spoken language won't be detected", flush=True)

stt_lock, tts_lock = Lock(), Lock()
FFMPEG = shutil.which("ffmpeg") or "/opt/homebrew/bin/ffmpeg"
# How sure detection must be before a call changes language. Short answers ("yes") are hard to place, and switching
# by mistake is worse than staying.
SWITCH_PROBABILITY = 0.9


def decode(audio: bytes) -> np.ndarray:
    """Any container a browser records to 16 kHz mono float samples, in memory."""
    out = subprocess.run([FFMPEG, "-nostdin", "-loglevel", "error", "-i", "pipe:0", "-f", "f32le", "-ac", "1",
                          "-ar", "16000", "pipe:1"], input=audio, capture_output=True, check=True, timeout=30)
    return np.frombuffer(out.stdout, dtype=np.float32)


def detect(samples: np.ndarray, current: str, allowed: list) -> str:
    """The language spoken, among the allowed ones; the current one unless another is clearly more likely."""
    if lid is None or len(allowed) < 2 or len(samples) < 16000 * 0.6:
        return current
    scores = lid.classify_batch(torch.from_numpy(samples.copy()).unsqueeze(0))[0][0]
    logits = torch.tensor([float(scores[LID_INDEX[c]]) for c in allowed])
    probs = torch.softmax(logits, 0)
    best = int(probs.argmax())
    return allowed[best] if allowed[best] == current or float(probs[best]) >= SWITCH_PROBABILITY else current


def transcribe(audio: bytes, language: str, languages: list, vocabulary: str):
    samples = decode(audio)
    allowed = [c for c in languages if c in stt] or ["en"]
    current = language if language in allowed else allowed[0]
    with stt_lock:
        lang = detect(samples, current, allowed)
        model = stt[lang]
        if lang != "en" and sum(c.isascii() for c in vocabulary) > len(vocabulary) / 2:
            # An English menu as the prompt makes the Telugu and Tamil models run words together; they do better
            # without one. A vocabulary in their own script helps.
            vocabulary = ""
        # One pass at temperature 0: no re-decoding at higher temperatures when unsure, which can take seconds. The
        # caller of this service decides what to do with a low-confidence result.
        segments, info = model.transcribe(samples, language=lang, beam_size=1, vad_filter=True, temperature=0.0,
                                          initial_prompt=vocabulary or None, condition_on_previous_text=False)
        segments = list(segments)
    text = " ".join(s.text.strip() for s in segments).strip()
    if not segments:
        return text, None, 1.0, lang
    weight = sum(max(1, s.end - s.start) for s in segments)
    logprob = sum(s.avg_logprob * max(1, s.end - s.start) for s in segments) / weight
    no_speech = max(s.no_speech_prob for s in segments)
    return text, round(logprob, 3), round(no_speech, 3), lang


def speak(text: str, voice: str = DEFAULT_VOICE, speed: float = 1.0) -> bytes:
    buf = io.BytesIO()
    speed = max(0.7, min(1.4, speed))
    if voice in piper:
        from piper import SynthesisConfig
        with tts_lock, wave.open(buf, "wb") as wf:
            piper[voice].synthesize_wav(text, wf, syn_config=SynthesisConfig(length_scale=1.0 / speed))
        return buf.getvalue()
    if voice not in CATALOGUE:
        voice = DEFAULT_VOICE
    with tts_lock, wave.open(buf, "wb") as wf:
        samples, rate = kokoro.create(text, voice=voice, speed=speed, lang=CATALOGUE[voice][1])
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(rate)
        wf.writeframes((np.clip(samples, -1, 1) * 32767).astype(np.int16).tobytes())
    return buf.getvalue()


def voices():
    out = [{"id": v, "name": n, "language": "en", "accent": a, "gender": g} for v, (n, a, g) in CATALOGUE.items()]
    out += [{"id": v, "name": n, "language": v[:2], "accent": v[:5].replace("_", "-"), "gender": g, "licence": lic}
            for v, (n, g, lic) in PIPER_CATALOGUE.items() if v in piper]
    return out


# Warm the models so the first caller doesn't wait for them.
transcribe(speak("Hi, can I get two chicken tikka and a garlic naan?"), "en", list(stt), "")
print(f"Voice service ready on 127.0.0.1:{PORT}: languages {', '.join(stt)}; detection {'on' if lid else 'off'}", flush=True)


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):  # one line per request, without the audio
        sys.stdout.write("%s %s\n" % (self.command, self.path.split("?")[0]))

    def _json(self, code, body):
        data = json.dumps(body, ensure_ascii=False).encode()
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
            self._json(200, {"ok": True, "stt": WHISPER, "device": DEVICE, "defaultVoice": DEFAULT_VOICE,
                             "englishOnly": ENGLISH_ONLY, "languages": list(stt), "detection": lid is not None})
        elif self.path == "/voices":
            self._json(200, voices())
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
            languages = [c[:8] for c in (params.get("languages") or [language])[0].split(",") if c][:10]
            vocabulary = urllib.parse.unquote_plus(self.headers.get("X-Vocabulary") or "")[:1000]
            try:
                text, logprob, no_speech, lang = transcribe(audio, language, languages, vocabulary)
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
