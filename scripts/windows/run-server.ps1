# Builds (if needed) and starts the chat server.
# Set env vars before running to override defaults, e.g.:
#   $env:CHAT_DB_PASSWORD = "secret"; .\scripts\windows\run-server.ps1

$ErrorActionPreference = "Stop"

$root = Split-Path -Path $PSScriptRoot -Parent | Split-Path -Parent
Set-Location $root

if (-not (Test-Path "out")) {
    Write-Host "Not built yet -- compiling first..."
    & "$PSScriptRoot\compile.ps1"
}

if (-not $env:CHAT_SERVER_PORT) { $env:CHAT_SERVER_PORT = "5050" }
if (-not $env:CHAT_DB_URL)      { $env:CHAT_DB_URL = "jdbc:mysql://localhost:3306/chatapp" }
if (-not $env:CHAT_DB_USER)     { $env:CHAT_DB_USER = "root" }
if (-not $env:CHAT_DB_PASSWORD) { $env:CHAT_DB_PASSWORD = "" }

Write-Host "Starting chat server on port $($env:CHAT_SERVER_PORT) ..."
java -cp "out;lib\*" com.chatapp.server.ChatServer
