#!/usr/bin/env bash
set -euo pipefail

report_dir=${1:?Pass a dedicated report directory}
mkdir -p "$report_dir"
report_dir=$(cd "$report_dir" && pwd)
container="hisab-ci-mongo-${RANDOM}-$$"
server_pid=''
cleanup() {
  if [[ -n "$server_pid" ]]; then kill "$server_pid" 2>/dev/null || true; fi
  docker logs "$container" >"$report_dir/mongodb.log" 2>&1 || true
  docker rm -f "$container" >/dev/null 2>&1 || true
}
trap cleanup EXIT
wait_for() {
  for ((attempt = 1; attempt <= 45; attempt++)); do
    if "$@" >/dev/null 2>&1; then return 0; fi
    sleep 1
  done
  printf 'Timeout waiting for %s\n' "$1" >&2
  return 1
}

docker run -d --name "$container" -p 127.0.0.1:27017:27017 mongo:8.0 --replSet rs0 --bind_ip_all
wait_for docker exec "$container" mongosh --quiet --eval 'quit(db.adminCommand({ping:1}).ok === 1 ? 0 : 1)'
docker exec "$container" mongosh --quiet --eval 'rs.initiate({_id:"rs0",members:[{_id:0,host:"localhost:27017"}]})'
wait_for docker exec "$container" mongosh --quiet --eval 'quit(db.hello().isWritablePrimary ? 0 : 1)'

export JWT_SECRET
JWT_SECRET=$(python3 -c 'import secrets; print(secrets.token_hex(32))')
export MONGO_URI='mongodb://127.0.0.1:27017/?replicaSet=rs0&serverSelectionTimeoutMS=5000'
export MONGO_DATABASE=hisab_ci HOST=127.0.0.1 PORT=18081 HISAB_ENV=production
export UPLOAD_DIR="$report_dir/uploads"
hisab-server/build/install/hisab-server/bin/hisab-server >"$report_dir/hisab-server.log" 2>&1 &
server_pid=$!
wait_for curl --fail --silent --max-time 2 http://127.0.0.1:18081/healthz
for path in health healthz ready; do
  status=$(curl --silent --show-error --head --max-time 5 --output "$report_dir/$path-head.headers" --write-out '%{http_code}' "http://127.0.0.1:18081/$path")
  test "$status" = 200
done
python3 scripts/qa/check_api.py --extended --port 18081 | tee "$report_dir/api-regression.txt"
HISAB_QA_MONGO_CONTAINER="$container" python3 scripts/qa/check_pagination.py --port 18081 | tee "$report_dir/pagination-regression.txt"
python3 -m venv "$report_dir/qa-python"
"$report_dir/qa-python/bin/python" -m pip install --disable-pip-version-check 'pymongo==4.19.0'
"$report_dir/qa-python/bin/python" scripts/qa/check_integrity.py | tee "$report_dir/integrity-regression.txt"
"$report_dir/qa-python/bin/python" scripts/qa/check_splits.py | tee "$report_dir/split-regression.txt"
"$report_dir/qa-python/bin/python" scripts/qa/check_legacy_media.py | tee "$report_dir/legacy-media-regression.txt"
"$report_dir/qa-python/bin/python" scripts/qa/check_notifications.py | tee "$report_dir/notification-api.txt"
(cd hisab-server && MONGO_DATABASE=hisab_phase_notification_ci bash ./gradlew --no-daemon notificationIntegrationTest) | tee "$report_dir/notification-delivery.txt"
"$report_dir/qa-python/bin/python" scripts/qa/check_media.py --restart-file "$report_dir/../hisab-media-restart.json" | tee "$report_dir/media-regression.txt"
"$report_dir/qa-python/bin/python" scripts/qa/check_archives.py | tee "$report_dir/archive-regression.txt"

# Existing accounts must not acquire a privacy acknowledgment during a server restart.
docker exec "$container" mongosh hisab_ci --quiet --eval 'db.userDocument.updateMany({}, {$unset:{privacyPolicyVersion:"",privacyPolicyAcknowledgmentVersion:"",privacyPolicyAcceptedAt:"",privacyPolicyHistory:""}})'
# Startup must restore missing templates while preserving administrator edits.
docker exec "$container" mongosh hisab_ci --quiet --eval 'if (db.invite_message_document.countDocuments({}) !== 100) quit(1); db.invite_message_document.updateOne({key:"invite-message-001"}, {$set:{text:"Retain this edited template",active:false}}); db.invite_message_document.deleteOne({key:"invite-message-002"})'
kill "$server_pid"
wait "$server_pid" || true
hisab-server/build/install/hisab-server/bin/hisab-server >>"$report_dir/hisab-server.log" 2>&1 &
server_pid=$!
wait_for curl --fail --silent --max-time 2 http://127.0.0.1:18081/health
"$report_dir/qa-python/bin/python" scripts/qa/check_media.py --restart-file "$report_dir/../hisab-media-restart.json" --verify-restart | tee -a "$report_dir/media-regression.txt"
docker exec "$container" mongosh hisab_ci --quiet --eval 'quit(db.userDocument.countDocuments({privacyPolicyAcceptedAt:{$exists:true}}) === 0 ? 0 : 1)'
docker exec "$container" mongosh hisab_ci --quiet --eval 'quit(db.invite_message_document.countDocuments({}) === 100 && db.invite_message_document.countDocuments({key:"invite-message-001",text:"Retain this edited template",active:false}) === 1 ? 0 : 1)'

# An established server must report unavailable after its database stops.
docker stop "$container" >/dev/null
status=$(curl --silent --show-error --max-time 5 --output "$report_dir/health-unavailable.json" --write-out '%{http_code}' http://127.0.0.1:18081/health)
test "$status" = 503
python3 -c 'import json,sys; assert json.load(open(sys.argv[1])) == {"status":"unavailable"}' "$report_dir/health-unavailable.json"
for path in health healthz ready; do
  status=$(curl --silent --show-error --head --max-time 5 --output "$report_dir/$path-head-unavailable.headers" --write-out '%{http_code}' "http://127.0.0.1:18081/$path")
  test "$status" = 503
done
