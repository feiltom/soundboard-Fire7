#!/usr/bin/env bash
# Compile l'APK dans un conteneur Podman (aucun SDK Android ni JDK requis sur l'hôte).
#   ./build.sh            -> APK debug    -> dist/soundboard.apk
#   ./build.sh release    -> APK release  -> dist/soundboard.apk
set -euo pipefail
cd "$(dirname "$0")"

# Image cirruslabs : JDK 21 + platforms;android-36 + build-tools;36.0.0.
# Épinglée par digest (index multi-arch) : le build est reproductible même si le tag bouge.
IMAGE="ghcr.io/cirruslabs/android-sdk:36@sha256:f9b3ea9ed2b5fc9522adae82c7b4622ab7aa54207ef532c8e615a347dca08f31"
CACHE_VOLUME="gradle-cache"

case "${1:-debug}" in
  debug|assembleDebug)     TASK=assembleDebug;   VARIANT=debug ;;
  release|assembleRelease) TASK=assembleRelease; VARIANT=release ;;
  *) echo "Usage : $0 [debug|release]" >&2; exit 2 ;;
esac

if ! command -v podman >/dev/null 2>&1; then
  echo "Erreur : podman est introuvable. Installez-le : https://podman.io/docs/installation" >&2
  exit 1
fi

# macOS / Windows (Git Bash, MSYS) : les conteneurs tournent dans une VM, la "podman machine".
case "$(uname -s)" in
  Darwin|MINGW*|MSYS*|CYGWIN*)
    if ! podman machine list --format '{{.Name}}' 2>/dev/null | grep -q .; then
      echo "Aucune podman machine n'existe. Créez-la (4 Go de RAM conseillés) puis relancez :" >&2
      echo "  podman machine init --memory 4096 && podman machine start" >&2
      exit 1
    fi
    if ! podman info >/dev/null 2>&1; then
      echo "La podman machine est arrêtée : démarrage…"
      podman machine start
    fi
    ;;
esac

# Hôte ARM (Mac Apple Silicon, Linux arm64) : on force l'image amd64, car l'outil aapt2
# qu'utilise le plugin Android n'existe qu'en x86_64 sous Linux.
PLATFORM_ARGS=()
case "$(uname -m)" in
  arm64|aarch64) PLATFORM_ARGS=(--platform linux/amd64) ;;
esac

podman volume exists "$CACHE_VOLUME" || podman volume create "$CACHE_VOLUME" >/dev/null

echo "==> ./gradlew $TASK dans $IMAGE"
podman run --rm \
  "${PLATFORM_ARGS[@]}" \
  --userns=keep-id \
  -v "$PWD":/project:Z \
  -v "$CACHE_VOLUME":/gradle-cache \
  -e GRADLE_USER_HOME=/gradle-cache \
  -e HOME=/tmp \
  -e ANDROID_USER_HOME=/tmp/.android \
  -w /project \
  "$IMAGE" \
  sh ./gradlew --no-daemon "$TASK"

APK="app/build/outputs/apk/$VARIANT/app-$VARIANT.apk"
if [ ! -f "$APK" ]; then
  echo "Erreur : APK introuvable ($APK)" >&2
  exit 1
fi
mkdir -p dist
cp "$APK" dist/soundboard.apk
echo "==> APK prêt : dist/soundboard.apk"
