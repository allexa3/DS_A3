# Builds the images and deploys the stack on Docker Swarm (Windows PowerShell).  Usage: .\deploy.ps1 [stack-name]
param([string]$Stack = "ems")
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

if (-not (Test-Path .env)) { throw "No .env found: copy .env.example to .env and edit it first." }
# docker stack deploy reads variables from the environment, not from .env
Get-Content .env | Where-Object { $_ -match '^\s*[^#\s][^=]*=' } | ForEach-Object {
    $name, $value = $_ -split '=', 2
    [Environment]::SetEnvironmentVariable($name.Trim(), $value.Trim(), "Process")
}

if ((docker info --format '{{.Swarm.LocalNodeState}}') -ne "active") {
    Write-Host "== initialising Docker Swarm"
    docker swarm init | Out-Null
}
Write-Host "== building images"
docker compose -f docker-stack.yml build
if ($LASTEXITCODE -ne 0) { throw "build failed" }
Write-Host "== deploying stack '$Stack'"
docker stack deploy --detach=true -c docker-stack.yml $Stack
Write-Host "Started. Follow the start-up with:  docker stack services $Stack"
