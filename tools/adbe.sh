#!/usr/bin/env bash
# adb against the EMULATOR only (never a physical device that happens to be attached). Usage: tools/adbe.sh [-s serial] <adb args>
SER=emulator-5554
if [ "$1" = "-s" ]; then SER="$2"; shift 2; fi
case "$SER" in emulator-*) ;; *) echo "refusing: $SER is not an emulator" >&2; exit 2;; esac
exec "$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe" -s "$SER" "$@"
