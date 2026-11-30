#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
FORCE_BUILD=false
if [[ "${1:-}" == "--build" || "${1:-}" == "-b" ]]; then
  FORCE_BUILD=true
fi

# Collect connected ADB devices (wired, wireless, virtual)
DEVICE_LINES=()
while IFS= read -r line; do
  [[ -z "$line" ]] && continue
  serial=$(awk '{print $1}' <<<"$line")
  state=$(awk '{print $2}' <<<"$line")
  if [[ "$state" == "device" ]]; then
    DEVICE_LINES+=("$line")
  fi
done < <(adb devices -l | tail -n +2)

if [[ ${#DEVICE_LINES[@]} -eq 0 ]]; then
  echo "No connected ADB devices found."
  echo "Connect a wired USB device, start an emulator, or run: adb connect <ip:port>"
  exit 1
fi

SERIALS=()
LABELS=()
for line in "${DEVICE_LINES[@]}"; do
  serial=$(awk '{print $1}' <<<"$line")
  model=$(sed -n 's/.*model:\([^ ]*\).*/\1/p' <<<"$line")
  if [[ -z "$model" ]]; then
    model=$(adb -s "$serial" shell getprop ro.product.model 2>/dev/null | tr -d '\r' || true)
  fi
  [[ -z "$model" ]] && model="Unknown"

  if [[ "$serial" == emulator-* ]]; then
    kind="Virtual"
  elif [[ "$serial" == *:* || "$serial" == *_adb-tls-connect* ]]; then
    kind="Wireless"
  else
    kind="Wired"
  fi

  SERIALS+=("$serial")
  LABELS+=("[$kind] $serial ($model)")
done

echo "Select target ADB device:"
for i in "${!SERIALS[@]}"; do
  echo "  $((i + 1))) ${LABELS[$i]}"
done
if [[ ${#SERIALS[@]} -gt 1 ]]; then
  echo "  a) All connected devices"
fi
echo "  q) Cancel"

read -rp "Choice [1]: " CHOICE
CHOICE="${CHOICE:-1}"

TARGETS=()
if [[ "$CHOICE" == "q" || "$CHOICE" == "Q" ]]; then
  echo "Cancelled."
  exit 0
elif [[ ( "$CHOICE" == "a" || "$CHOICE" == "A" ) && ${#SERIALS[@]} -gt 1 ]]; then
  TARGETS=("${SERIALS[@]}")
elif [[ "$CHOICE" =~ ^[0-9]+$ ]] && (( CHOICE >= 1 && CHOICE <= ${#SERIALS[@]} )); then
  TARGETS=("${SERIALS[$((CHOICE - 1))]}")
else
  echo "Invalid selection: $CHOICE"
  exit 1
fi

# Check if a recent, up-to-date debug APK already exists
NEEDS_BUILD=false
if [[ "$FORCE_BUILD" == true || ! -f "$APK_PATH" ]]; then
  NEEDS_BUILD=true
else
  NEWER_FILES=$(find app/src app/build.gradle.kts app/google-services.json build.gradle.kts gradle/libs.versions.toml -type f -newer "$APK_PATH" 2>/dev/null | head -n 1 || true)
  if [[ -n "$NEWER_FILES" ]]; then
    NEEDS_BUILD=true
  fi
fi

if [[ "$NEEDS_BUILD" == true ]]; then
  if [[ -d "/opt/android-studio/jbr" ]]; then
    export JAVA_HOME="/opt/android-studio/jbr"
    GRADLE_JAVA_ARG="-Dorg.gradle.java.home=/opt/android-studio/jbr"
  else
    GRADLE_JAVA_ARG=""
  fi
  echo "Building debug APK (com.example.warbage)..."
  ./gradlew assembleDebug ${GRADLE_JAVA_ARG:+"$GRADLE_JAVA_ARG"}
else
  echo "Recent debug APK is up-to-date ($APK_PATH). Skipping build."
fi

for SERIAL in "${TARGETS[@]}"; do
  echo "Installing on $SERIAL..."
  adb -s "$SERIAL" install -r "$APK_PATH"
  echo "Launching on $SERIAL..."
  adb -s "$SERIAL" shell am start -n com.example.warbage/com.warbage.recycling.MainActivity
done

echo "Done!"
