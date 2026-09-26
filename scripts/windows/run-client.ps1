# Builds (if needed) and launches a terminal client.
# Usage: .\scripts\windows\run-client.ps1 [host] [port]

$ErrorActionPreference = "Stop"

$root = Split-Path -Path $PSScriptRoot -Parent | Split-Path -Parent
Set-Location $root

if (-not (Test-Path "out")) {
    Write-Host "Not built yet -- compiling first..."
    & "$PSScriptRoot\compile.ps1"
}

java -cp "out;lib\*" com.chatapp.client.ChatClient @args
