# Compiles the chat app without Maven.
# Downloads the 3 required jars into .\lib (skipped if already present),
# then compiles every .java file into .\out.
#
# Run from anywhere; it locates the project root itself.

$ErrorActionPreference = "Stop"

$root = Split-Path -Path $PSScriptRoot -Parent | Split-Path -Parent
Set-Location $root

$libDir = "lib"
$outDir = "out"

New-Item -ItemType Directory -Force -Path $libDir | Out-Null
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

$jars = @{
    "mysql-connector-j-8.4.0.jar" = "https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/8.4.0/mysql-connector-j-8.4.0.jar"
    "HikariCP-5.1.0.jar"          = "https://repo1.maven.org/maven2/com/zaxxer/HikariCP/5.1.0/HikariCP-5.1.0.jar"
    "slf4j-api-1.7.36.jar"        = "https://repo1.maven.org/maven2/org/slf4j/slf4j-api/1.7.36/slf4j-api-1.7.36.jar"
}

foreach ($name in $jars.Keys) {
    $path = Join-Path $libDir $name
    if (-not (Test-Path $path)) {
        Write-Host "Downloading $name ..."
        Invoke-WebRequest -Uri $jars[$name] -OutFile $path
    }
}

Write-Host "Compiling..."
Get-ChildItem -Path "src\main\java" -Recurse -Filter "*.java" |
    ForEach-Object { $_.FullName } |
    Set-Content "sources.txt"

javac -cp "$libDir\*" -d $outDir "@sources.txt"

Write-Host "Build complete. Classes are in .\$outDir"
