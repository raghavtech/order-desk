#!/bin/sh
# One-time setup for Telugu and Tamil: Piper voices, the fine-tuned Whisper models, and language detection.
#   ./voice/setup_languages.sh          (after the English setup at the top of voice.sh)
# Downloads about 1.5 GB. The Whisper models are converted to CTranslate2 here; that step needs torch and
# transformers, which are installed into the venv along with speechbrain (language detection uses torch too).
set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
PY="$DIR/.venv/bin/python"
"$DIR/.venv/bin/pip" install -q -r "$DIR/requirements.txt" -r "$DIR/requirements-languages.txt"

mkdir -p "$DIR/models/piper"
B=https://huggingface.co/rhasspy/piper-voices/resolve/main
for v in te/te_IN/maya/medium/te_IN-maya-medium te/te_IN/padmavathi/medium/te_IN-padmavathi-medium \
         te/te_IN/venkatesh/medium/te_IN-venkatesh-medium ta/ta_IN/google/medium/ta_IN-google-medium; do
  f="$DIR/models/piper/$(basename "$v")"
  [ -f "$f.onnx" ] || { curl -sfL -o "$f.onnx" "$B/$v.onnx" && curl -sfL -o "$f.onnx.json" "$B/$v.onnx.json"; }
done
for g in male female; do
  f="$DIR/models/piper/ta_IN-rasa_$g-medium"
  R="https://huggingface.co/tinisoft/piper-ta_IN-rasa_$g-medium/resolve/main/ta_IN-rasa_$g-medium"
  [ -f "$f.onnx" ] || { curl -sfL -o "$f.onnx" "$R.onnx" && curl -sfL -o "$f.onnx.json" "$R.onnx.json"; }
done

for l in telugu tamil; do
  out="$DIR/models/whisper/whisper-$l-small-ct2"
  if [ ! -f "$out/model.bin" ]; then
    echo "Converting vasista22/whisper-$l-small..."
    "$DIR/.venv/bin/ct2-transformers-converter" --model "vasista22/whisper-$l-small" --output_dir "$out" --quantization float16 --force
    # The model repo has no tokenizer.json, which faster-whisper needs; write it from the slow tokenizer.
    "$PY" -c "from transformers import WhisperTokenizerFast as T; T.from_pretrained('vasista22/whisper-$l-small').save_pretrained('$out/tok')"
    mv "$out/tok/tokenizer.json" "$out/" && rm -rf "$out/tok"
  fi
done
echo "Done. Restart the voice service: voice/voice.sh stop && voice/voice.sh start"
