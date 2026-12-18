# One-command SearchForge demo (Windows). Uses Docker when available, otherwise runs backend + frontend locally.
#   .\scripts\demo.ps1          # search, semantic search, reranking, extractive answers
#   .\scripts\demo.ps1 -AI      # also free local AI answers via Ollama (downloads an open model once)
param([switch]$AI)
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')

$docker = Get-Command docker -ErrorAction SilentlyContinue
if ($docker) {
    docker info *> $null
    if ($LASTEXITCODE -eq 0) {
        if ($AI) { docker compose -f docker-compose.demo.yml --profile ai up --build }
        else { docker compose -f docker-compose.demo.yml up --build }
        exit $LASTEXITCODE
    }
}

Write-Host 'Docker not found: starting the backend (Java 21) and the frontend (Node 20) directly.'
Write-Host 'Open http://localhost:5173 once both are up. Close the backend window to stop it.'
Start-Process -FilePath 'cmd.exe' -ArgumentList '/c', 'mvnw.cmd -q spring-boot:run -Dspring-boot.run.profiles=dev' -WorkingDirectory (Join-Path $PWD 'backend')
Set-Location frontend
if (-not (Test-Path node_modules)) { npm ci }
npm run dev
