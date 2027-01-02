#!/usr/bin/env bash
# Starts a vanilla 26.3 server in offline mode and joins it with the desktop client built from the pinned
# upstream commit with this repository's patches applied.
# Pass condition: the server's log shows the login. Everything else is evidence in the logs.
set -u
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

# ---- what the client needs before it will reach a server: the game's assets and Falcon's data tables ----
mkdir -p deps && cd deps
version_json=$(curl -sS https://piston-meta.mojang.com/mc/game/version_manifest_v2.json \
  | python3 -c "import json,sys; d=json.load(sys.stdin); print([v['url'] for v in d['versions'] if v['id']=='26.3'][0])")
echo "26.3 version json: $version_json"
curl -sS "$version_json" -o version.json
client_jar=$(python3 -c "import json; print(json.load(open('version.json'))['downloads']['client']['url'])")
server_jar=$(python3 -c "import json; print(json.load(open('version.json'))['downloads']['server']['url'])")
echo "client jar: $client_jar"
curl -sSLo client.jar "$client_jar"
rm -rf assets && unzip -q client.jar 'assets/*' -d assets
ls assets/assets/minecraft/textures/gui/title/minecraft.png assets/assets/minecraft/font/default.json \
   assets/assets/minecraft/lang/en_us.json assets/assets/minecraft/texts/splashes.txt
# Falcon's data tables: the same zip the launcher downloads, at the address it carries.
curl -sSLo falcon-data-26.3.zip https://github.com/itarqos5/Falcon/releases/download/v1.2.0/falcon-data-26.3.zip
echo "e32757140d4974aa622a0505c5db377d2244685cc202f3fe1de5cad5e9e91309  falcon-data-26.3.zip" | sha256sum -c
rm -rf ../data && mkdir -p ../data && unzip -q -o falcon-data-26.3.zip -d ../data
ls ../data | head -20
cd "$root"

# ---- the server ----
mkdir -p server && cd server
echo "server jar: $server_jar"
curl -sSLo server.jar "$server_jar"
ls -l server.jar
echo "eula=true" > eula.txt
{
  echo "online-mode=false"
  echo "white-list=false"
  echo "enforce-whitelist=false"
  echo "level-type=minecraft:flat"
  echo "spawn-protection=0"
  echo "max-players=5"
  echo "view-distance=4"
} > server.properties
nohup java -Xmx1500M -jar server.jar nogui > server.log 2>&1 &
for i in $(seq 1 120); do
  if grep -q "Done (" server.log; then echo "server up after $((i * 2))s"; break; fi
  sleep 2
done
tail -5 server.log
cd "$root"

# ---- the client ----
export LIBGL_ALWAYS_SOFTWARE=1
timeout 240 xvfb-run -a ./build/Falcon --connect 127.0.0.1:25565 --username Joiner \
  --assets "$root/deps/assets/assets" --data "$root/data" --size 800x480 > client.log 2>&1
echo "client exit: $?"
echo "=== the client ==="
grep -iE "join|connect|encrypt|logged|world|error|fatal" client.log | head -40
echo "=== the server ==="
grep -iE "Joiner|logged in|joined|UUID" server/server.log | head -20
if grep -qiE "joined the game|logged in" server/server.log; then
  echo "PASS: the client logged in to a 26.3 offline-mode server"
else
  echo "FAIL: no login in the server log"
  exit 1
fi
