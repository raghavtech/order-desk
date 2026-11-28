#!/bin/sh
# Starts and stops the Order Desk voice service (local speech recognition and speech for the phone assistant).
#   ./voice/voice.sh start | stop | status
# First time:
#   python3 -m venv voice/.venv && voice/.venv/bin/pip install -r voice/requirements.txt
#   Kokoro model files go in voice/models/kokoro: kokoro-v1.0.onnx and voices-v1.0.bin, from
#   https://github.com/thewh1teagle/kokoro-onnx/releases/tag/model-files-v1.0. Whisper downloads itself on first start.
#   Telugu and Tamil, once more: voice/setup_languages.sh (Piper voices, fine-tuned Whisper models, language detection).
DIR="$(cd "$(dirname "$0")" && pwd)"
PID_FILE="$DIR/voice.pid"
LOG="$DIR/voice.log"
PORT="${VOICE_PORT:-8587}"
running() { [ -f "$PID_FILE" ] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null; }
case "$1" in
  start)
    if running; then echo "Voice service is already running (PID $(cat "$PID_FILE"))"; exit 0; fi
    if [ ! -x "$DIR/.venv/bin/python" ]; then echo "The voice service isn't installed. See the top of $0."; exit 1; fi
    nohup "$DIR/.venv/bin/python" "$DIR/voice_service.py" >"$LOG" 2>&1 &
    echo $! >"$PID_FILE"
    printf 'Starting the voice service'
    for i in $(seq 1 120); do
      if curl -sf "http://127.0.0.1:$PORT/health" >/dev/null 2>&1; then echo; echo "Voice service is running on 127.0.0.1:$PORT"; exit 0; fi
      if ! running; then echo; echo "It stopped. See $LOG"; exit 1; fi
      printf '.'; sleep 1
    done
    echo; echo "Still loading; see $LOG" ;;
  stop)
    if running; then kill "$(cat "$PID_FILE")"; rm -f "$PID_FILE"; echo "Voice service stopped"; else rm -f "$PID_FILE"; echo "Voice service is not running"; fi ;;
  status)
    if running; then echo "Voice service is running (PID $(cat "$PID_FILE"))"; curl -s "http://127.0.0.1:$PORT/health"; echo; else echo "Voice service is not running"; fi ;;
  *) echo "Usage: $0 start|stop|status"; exit 2 ;;
esac
