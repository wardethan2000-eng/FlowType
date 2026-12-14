#!/usr/bin/env bash
# Syncs FlowType's dictionary.json from the connected Android phone (over adb)
# to ~/.config/flowtype/dictionary.json on this laptop.
#
# Usage:
#   scripts/sync-dictionary.sh                  pull from phone over adb (merging with local entries)
#   scripts/sync-dictionary.sh --replace        overwrite laptop dictionary with the phone's copy
#   scripts/sync-dictionary.sh --file PATH      import/merge an exported dictionary.json file
#
# Prints counts only, never dictionary words or snippets.
set -euo pipefail

PKG="com.ethanward.flowtype"
DEST_DIR="${FLOWTYPE_CONFIG_DIR:-$HOME/.config/flowtype}"
DEST="$DEST_DIR/dictionary.json"
REPLACE=0
SRC_FILE=""

while [ $# -gt 0 ]; do
  case "$1" in
    --replace) REPLACE=1 ;;
    --file) shift; SRC_FILE="${1:-}" ;;
    *) echo "unknown option: $1" >&2; exit 2 ;;
  esac
  shift
done

TMP="$(mktemp)"
trap 'rm -f "$TMP"' EXIT

if [ -n "$SRC_FILE" ]; then
  [ -f "$SRC_FILE" ] || { echo "file not found: $SRC_FILE" >&2; exit 1; }
  cp "$SRC_FILE" "$TMP"
else
  if ! command -v adb >/dev/null 2>&1; then
    echo "adb not found; install android-tools first" >&2
    exit 1
  fi

  SERIAL="$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
  if [ -z "$SERIAL" ]; then
    echo "no phone connected over adb (plug in USB or connect Wireless Debugging first)" >&2
    exit 1
  fi

  if ! adb -s "$SERIAL" shell "run-as $PKG cat files/dictionary.json" > "$TMP" 2>/dev/null || [ ! -s "$TMP" ]; then
    echo "no dictionary.json found on the phone yet" >&2
    exit 1
  fi
fi

mkdir -p "$DEST_DIR"
chmod 700 "$DEST_DIR"

python3 - "$TMP" "$DEST" "$REPLACE" <<'PY'
import json, os, sys

src_path, dst_path, replace = sys.argv[1], sys.argv[2], sys.argv[3] == "1"

with open(src_path, "r", encoding="utf-8") as f:
    phone = json.load(f)

if not replace and os.path.exists(dst_path):
    with open(dst_path, "r", encoding="utf-8") as f:
        local = json.load(f)
else:
    local = {}

def merge_words(a, b):
    seen = {}
    for w in (a or []) + (b or []):
        if isinstance(w, str) and w.strip():
            seen[w.strip().lower()] = w.strip()
    return sorted(seen.values(), key=str.lower)

def merge_pairs(a, b, key_field):
    merged = {}
    for item in (a or []) + (b or []):
        if isinstance(item, dict) and item.get(key_field):
            merged[str(item[key_field]).strip().lower()] = item
    return list(merged.values())

out = dict(phone)
if not replace and local:
    out["words"] = merge_words(local.get("words"), phone.get("words"))
    out["replacements"] = merge_pairs(local.get("replacements"), phone.get("replacements"), "from")
    out["snippets"] = merge_pairs(local.get("snippets"), phone.get("snippets"), "trigger")

tmp_out = dst_path + ".tmp"
with open(tmp_out, "w", encoding="utf-8") as f:
    json.dump(out, f, indent=2, ensure_ascii=False)
    f.write("\n")
os.chmod(tmp_out, 0o600)
os.replace(tmp_out, dst_path)

print(
    f"synced dictionary: words={len(out.get('words', []))} "
    f"replacements={len(out.get('replacements', []))} "
    f"snippets={len(out.get('snippets', []))}"
)
PY
