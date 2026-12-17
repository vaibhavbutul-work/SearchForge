#!/usr/bin/env sh
# Downloads the ONNX models used for real semantic search and reranking (~90 MB each):
#   all-MiniLM-L6-v2       bi-encoder embeddings (semantic.embedding.model-type=auto picks it up)
#   ms-marco-MiniLM-L-6-v2 cross-encoder for second-stage reranking (?rerank=true)
# Usage: scripts/download-model.sh [target-dir]   (default: ~/.cache/searchforge)
set -eu

DIR="${1:-${SEARCHFORGE_MODEL_DIR:-$HOME/.cache/searchforge}}"
mkdir -p "$DIR"

fetch() {
  name="$1"; url="$2"; target="$DIR/$name"
  if [ -s "$target" ]; then
    echo "Already present: $target"
    return 0
  fi
  echo "Downloading $name (~90 MB) ..."
  curl -fSL --retry 3 -o "$target.part" "$url"
  size=$(wc -c < "$target.part" | tr -d ' ')
  if [ "$size" -lt 50000000 ]; then
    rm -f "$target.part"
    echo "Download of $name looks incomplete ($size bytes); aborting." >&2
    exit 1
  fi
  mv "$target.part" "$target"
}

fetch all-MiniLM-L6-v2.onnx \
  "${SEARCHFORGE_MODEL_URL:-https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/main/onnx/model.onnx}"
fetch ms-marco-MiniLM-L-6-v2.onnx \
  "${SEARCHFORGE_RERANK_MODEL_URL:-https://huggingface.co/cross-encoder/ms-marco-MiniLM-L-6-v2/resolve/main/onnx/model.onnx}"

echo "Done. Restart the backend to enable real semantic search and reranking."
