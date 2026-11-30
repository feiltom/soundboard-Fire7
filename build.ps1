# Compile l'APK dans un conteneur Podman (aucun SDK Android ni JDK requis sur l'hôte).
#   .\build.ps1            -> APK debug    -> dist\soundboard.apk
#   .\build.ps1 release    -> APK release  -> dist\soundboard.apk
param([ValidateSet("debug", "release")][string]$Variant = "debug")

$ErrorActionPreference = "Stop"
Set-Location -Path $PSScriptRoot

# Image cirruslabs : JDK 21 + platforms;android-36 + build-tools;36.0.0, épinglée par digest.
$Image = "ghcr.io/cirruslabs/android-sdk:36@sha256:f9b3ea9ed2b5fc9522adae82c7b4622ab7aa54207ef532c8e615a347dca08f31"
$CacheVolume = "gradle-cache"
$Task = if ($Variant -eq "release") { "assembleRelease" } else { "assembleDebug" }

if (-not (Get-Command podman -ErrorAction SilentlyContinue)) {
    Write-Error "podman est introuvable. Installez Podman Desktop ou Podman pour Windows : https://podman.io"
}

# Sous Windows, les conteneurs tournent dans une VM (WSL ou Hyper-V) : la "podman machine".
$machines = podman machine list --format "{{.Name}}" 2>$null
if (-not $machines) {
    Write-Host "Aucune podman machine n'existe. Creez-la (4 Go de RAM conseilles) puis relancez :"
    Write-Host "  podman machine init --memory 4096; podman machine start"
    exit 1
}
podman info *> $null
if ($LASTEXITCODE -ne 0) {
    Write-Host "La podman machine est arretee : demarrage..."
    podman machine start
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

# Windows sur ARM : on force l'image amd64 (aapt2 n'existe qu'en x86_64 sous Linux).
$PlatformArgs = @()
if ($env:PROCESSOR_ARCHITECTURE -eq "ARM64") { $PlatformArgs = @("--platform", "linux/amd64") }

podman volume exists $CacheVolume
if ($LASTEXITCODE -ne 0) { podman volume create $CacheVolume | Out-Null }

Write-Host "==> ./gradlew $Task dans $Image"
$runArgs = @("run", "--rm") + $PlatformArgs + @(
    "--userns=keep-id",
    "-v", "$($PWD.Path):/project:Z",
    "-v", "$($CacheVolume):/gradle-cache",
    "-e", "GRADLE_USER_HOME=/gradle-cache",
    "-e", "HOME=/tmp",
    "-e", "ANDROID_USER_HOME=/tmp/.android",
    "-w", "/project",
    $Image,
    "sh", "./gradlew", "--no-daemon", $Task
)
& podman @runArgs
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$Apk = "app\build\outputs\apk\$Variant\app-$Variant.apk"
if (-not (Test-Path $Apk)) { Write-Error "APK introuvable ($Apk)" }
New-Item -ItemType Directory -Force -Path dist | Out-Null
Copy-Item $Apk dist\soundboard.apk -Force
Write-Host "==> APK pret : dist\soundboard.apk"
