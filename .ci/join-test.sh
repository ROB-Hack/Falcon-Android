#!/usr/bin/env bash
# Starts a vanilla 26.3 server in offline mode and joins it with the desktop client that was just built.
# Pass condition: the server logs the login. Everything else is evidence in the logs.
set -u
mkdir -p server
cd server
url=$(curl -sS https://piston-meta.mojang.com/mc/game/version_manifest_v2.json \
  | python3 -c "import json,sys; d=json.load(sys.stdin); print([v['url'] for v in d['versions'] if v['id']=='26.3'][0])")
echo "version json: $url"
server=$(curl -sS "$url" | python3 -c "import json,sys; print(json.load(sys.stdin)['downloads']['server']['url'])")
echo "server jar: $server"
curl -sSLo server.jar "$server"
ls -l server.jar
echo "eula=true" > eula.txt
{
  echo "online-mode=false"
  echo "level-type=minecraft:flat"
  echo "spawn-protection=0"
  echo "max-players=5"
  echo "view-distance=4"
} > server.properties
nohup java -Xmx1500M -jar server.jar nogui > server.log 2>&1 &
for i in $(seq 1 60); do
  if grep -q "Done (" server.log; then echo "server up after $((i * 2))s"; break; fi
  sleep 2
done
tail -5 server.log
cd ..
timeout 150 xvfb-run -a ./build/Falcon --connect 127.0.0.1:25565 --username Joiner --width 800 --height 480 > client.log 2>&1
echo "client exit: $?"
echo "=== the client ==="
grep -iE "join|connect|encrypt|logged|world" client.log | head -30
echo "=== the server ==="
grep -iE "Joiner|logged in|joined" server/server.log | head -20
if grep -qiE "joined the game|logged in" server/server.log; then
  echo "PASS: the client logged in to a 26.3 offline-mode server"
else
  echo "FAIL: no login in the server log"
  exit 1
fi
