# Downloads the all-MiniLM-L6-v2 ONNX embedding model used for real semantic search.
# With semantic.embedding.model-type=auto (the default), the backend picks it up automatically.
param(
    [string]$Target = (Join-Path $HOME ".cache/searchforge/all-MiniLM-L6-v2.onnx")
)
$ErrorActionPreference = "Stop"
$ModelUrl = if ($env:SEARCHFORGE_MODEL_URL) { $env:SEARCHFORGE_MODEL_URL } else { "https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/main/onnx/model.onnx" }

if ((Test-Path $Target) -and ((Get-Item $Target).Length -gt 0)) {
    Write-Host "Model already present: $Target"
    exit 0
}

New-Item -ItemType Directory -Force -Path (Split-Path $Target) | Out-Null
Write-Host "Downloading embedding model (~90 MB) to $Target ..."
$part = "$Target.part"
Invoke-WebRequest -Uri $ModelUrl -OutFile $part -UseBasicParsing

if ((Get-Item $part).Length -lt 50000000) {
    Remove-Item $part -Force
    throw "Download looks incomplete; aborting."
}

Move-Item $part $Target -Force
Write-Host "Done. Restart the backend to enable real semantic search."
