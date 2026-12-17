#!/usr/bin/env sh
# Downloads the all-MiniLM-L6-v2 ONNX embedding model used for real semantic search.
# With semantic.embedding.model-type=auto (the default), the backend picks it up automatically.
set -eu

MODEL_URL="${SEARCHFORGE_MODEL_URL:-https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/main/onnx/model.onnx}"
TARGET="${1:-$HOME/.cache/searchforge/all-MiniLM-L6-v2.onnx}"

if [ -s "$TARGET" ]; then
  echo "Model already present: $TARGET"
  exit 0
fi

mkdir -p "$(dirname "$TARGET")"
echo "Downloading embedding model (~90 MB) to $TARGET ..."
curl -fSL --retry 3 -o "$TARGET.part" "$MODEL_URL"

SIZE=$(wc -c < "$TARGET.part" | tr -d ' ')
if [ "$SIZE" -lt 50000000 ]; then
  rm -f "$TARGET.part"
  echo "Download looks incomplete ($SIZE bytes); aborting." >&2
  exit 1
fi

mv "$TARGET.part" "$TARGET"
echo "Done. Restart the backend to enable real semantic search."
