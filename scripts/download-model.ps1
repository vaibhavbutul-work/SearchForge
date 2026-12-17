# Downloads the ONNX models used for real semantic search and reranking (~90 MB each):
#   all-MiniLM-L6-v2       bi-encoder embeddings (semantic.embedding.model-type=auto picks it up)
#   ms-marco-MiniLM-L-6-v2 cross-encoder for second-stage reranking (?rerank=true)
param(
    [string]$Dir = $(if ($env:SEARCHFORGE_MODEL_DIR) { $env:SEARCHFORGE_MODEL_DIR } else { Join-Path $HOME ".cache/searchforge" })
)
$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Force -Path $Dir | Out-Null

function Get-OnnxModel([string]$Name, [string]$Url) {
    $target = Join-Path $Dir $Name
    if ((Test-Path $target) -and ((Get-Item $target).Length -gt 0)) {
        Write-Host "Already present: $target"
        return
    }
    Write-Host "Downloading $Name (~90 MB) ..."
    $part = "$target.part"
    Invoke-WebRequest -Uri $Url -OutFile $part -UseBasicParsing
    if ((Get-Item $part).Length -lt 50000000) {
        Remove-Item $part -Force
        throw "Download of $Name looks incomplete; aborting."
    }
    Move-Item $part $target -Force
}

$embedUrl = if ($env:SEARCHFORGE_MODEL_URL) { $env:SEARCHFORGE_MODEL_URL } else { "https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/main/onnx/model.onnx" }
$rerankUrl = if ($env:SEARCHFORGE_RERANK_MODEL_URL) { $env:SEARCHFORGE_RERANK_MODEL_URL } else { "https://huggingface.co/cross-encoder/ms-marco-MiniLM-L-6-v2/resolve/main/onnx/model.onnx" }
Get-OnnxModel "all-MiniLM-L6-v2.onnx" $embedUrl
Get-OnnxModel "ms-marco-MiniLM-L-6-v2.onnx" $rerankUrl
Write-Host "Done. Restart the backend to enable real semantic search and reranking."
