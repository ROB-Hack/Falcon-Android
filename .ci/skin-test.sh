#!/usr/bin/env bash
# The local skin, one case at a time: what the client says and does about skin.png in the game folder.
# Each case is a fresh game folder, one run of the client with --capture (one frame, then exit), and the
# client's own line about the skin. The cases are Muse's acceptance list, minus what needs eyes on a phone.
set -u
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

# ---- what the client needs before it will draw anything: the game's assets and Falcon's data tables ----
mkdir -p deps && cd deps
version_json=$(curl -sS https://piston-meta.mojang.com/mc/game/version_manifest_v2.json \
  | python3 -c "import json,sys; d=json.load(sys.stdin); print([v['url'] for v in d['versions'] if v['id']=='26.3'][0])")
curl -sS "$version_json" -o version.json
client_jar=$(python3 -c "import json; print(json.load(open('version.json'))['downloads']['client']['url'])")
curl -sSLo client.jar "$client_jar"
rm -rf assets && unzip -q client.jar 'assets/*' -d assets
curl -sSLo falcon-data-26.3.zip https://github.com/itarqos5/Falcon/releases/download/v1.2.0/falcon-data-26.3.zip
echo "e32757140d4974aa622a0505c5db377d2244685cc202f3fe1de5cad5e9e91309  falcon-data-26.3.zip" | sha256sum -c
rm -rf ../data && mkdir -p ../data && unzip -q -o falcon-data-26.3.zip -d ../data
cd "$root"

# ---- the pictures the cases use ----
mkdir -p cases
python3 - <<'PY'
import struct, zlib

def write_png(path, w, h, pixel):
    raw = bytearray()
    for y in range(h):
        raw.append(0)
        for x in range(w):
            raw.extend(pixel(x, y))
    def chunk(tag, data):
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xFFFFFFFF)
    header = struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)
    with open(path, 'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', header) + chunk(b'IDAT', zlib.compress(bytes(raw))) + chunk(b'IEND', b''))

# A skin that is clearly a skin: opaque body, one transparent pixel, a red face.
def skin(x, y):
    if x == 0 and y == 0:
        return (0, 0, 0, 0)
    if 8 <= x < 16 and 8 <= y < 16:
        return (200, 40, 40, 255)
    return (90, 140, 220, 255)

write_png('cases/classic-64x64.png', 64, 64, skin)
write_png('cases/legacy-64x32.png', 64, 32, skin)
write_png('cases/wrong-63x64.png', 63, 64, skin)
PY
printf 'this is not a png\n' > cases/broken.png
python3 - <<'PY'
import struct, zlib
w = h = 512
raw = bytearray()
for y in range(h):
    raw.append(0)
    raw.extend(b'\x20\x40\x60\xff' * w)
def chunk(tag, data):
    return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xFFFFFFFF)
with open('cases/huge.png', 'wb') as f:
    f.write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(bytes(raw), 0)) + chunk(b'IEND', b''))
PY
ls -l cases

# ---- the cases ----
failures=0
case_run() {  # <case name> <what the client must say (empty: nothing at all)> <game folder> [options file line]
    local name="$1" expect="$2" dir="$3" options="${4:-}"
    rm -rf "$dir" && mkdir -p "$dir"
    if [ -n "$options" ]; then printf '%s\n' "$options" > "$dir/falcon_options.txt"; fi
    if [ -f "cases/$name.png" ]; then cp "cases/$name.png" "$dir/skin.png"; fi
    local log="$root/cases/$name.log"
    timeout 180 xvfb-run -a ./build/Falcon --assets "$root/deps/assets/assets" --data "$root/data" \
      --game-dir "$dir" --capture "$root/cases/$name-frame.png" --size 320x240 > "$log" 2>&1
    local code=$?
    local line
    line=$(grep -m1 "\[skin\]" "$log" || true)
    if [ -z "$expect" ]; then
        if [ -n "$line" ]; then
            echo "FAIL $name: expected no skin line, got: $line"; failures=$((failures + 1)); return
        fi
        echo "ok   $name: no skin.png, no line at all, the client ran as before (exit $code)"
    else
        if ! printf '%s' "$line" | grep -qF "$expect"; then
            echo "FAIL $name: expected \"$expect\", got: ${line:-nothing} (exit $code)"
            tail -5 "$log"; failures=$((failures + 1)); return
        fi
        echo "ok   $name: $line"
    fi
}

case_run none          ""                                   "$root/cases/none"
case_run classic-64x64 "64x64, classic arms"                "$root/cases/classic"
case_run classic-64x64 "64x64, slim arms"                   "$root/cases/slim"   "localSkinSlim:true"
case_run legacy-64x32  "64x32, so classic arms"             "$root/cases/legacy" "localSkinSlim:true"
case_run broken        "is not a PNG this client can read"  "$root/cases/broken"
case_run wrong-63x64   "is 63x64; a skin is 64x64 or 64x32" "$root/cases/wrong"
case_run huge          "which is not a skin"                "$root/cases/huge"

echo
if [ "$failures" -ne 0 ]; then echo "$failures case(s) failed"; exit 1; fi
echo "PASS: every local-skin case behaved as expected"
