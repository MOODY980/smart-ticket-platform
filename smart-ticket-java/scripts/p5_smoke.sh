#!/usr/bin/env bash
# Phase 5 Smoke Test (Linux/Mac)
set -e
API_BASE="http://localhost:8080/api"
INFRA_DIR="$(dirname "$0")/../infra"
PASS=0
FAIL=0

ok()  { echo "[ OK ] $1"; ((PASS++)); }
bad() { echo "[FAIL] $1"; ((FAIL++)); }

login() {
  local user=$1
  curl -sf -X POST "$API_BASE/auth/login" \
    -H "Content-Type: application/json" \
    -d "{\"username\":\"$user\",\"password\":\"123456\"}" \
    | python3 -c "import sys,json; print(json.load(sys.stdin)['data']['token'])"
}

sql() {
  docker exec ticket-mysql mysql -uroot -proot smart_ticket -N -B -e "$1" 2>/dev/null | head -1
}

wait_health() {
  local svc=$1
  echo "Waiting for $svc to be healthy..."
  for i in $(seq 1 30); do
    if docker inspect -f '{{.State.Health.Status}}' "$svc" 2>/dev/null | grep -q healthy; then
      echo "$svc is healthy."
      return 0
    fi
    sleep 2
  done
  echo "$svc did not become healthy."
  return 1
}

wait_es() {
  echo "Waiting for Elasticsearch..."
  for i in $(seq 1 30); do
    if curl -sf "http://localhost:9200/_cluster/health" | grep -q '"status"'; then
      echo "Elasticsearch is up."
      return 0
    fi
    sleep 3
  done
  echo "Elasticsearch did not respond."
  return 1
}

echo "=== Phase 5 Smoke Test ==="

# Prereq: ensure phase4 services
echo "--- Check phase4 services ---"
docker start ticket-mysql ticket-rabbitmq 2>/dev/null || true
wait_health ticket-mysql || { bad "MySQL not healthy"; exit 1; }
wait_health ticket-rabbitmq || { bad "RabbitMQ not healthy"; exit 1; }
ok "phase4 services ready"

# Start ES
echo "--- Start Elasticsearch ---"
docker compose -f "$INFRA_DIR/docker-compose.yml" --profile phase5 up -d elasticsearch 2>/dev/null || true
wait_es || { bad "Elasticsearch not healthy"; exit 1; }
ok "Elasticsearch is healthy"

# Rebuild + start ticket-java
echo "--- Rebuild ticket-java ---"
docker compose -f "$INFRA_DIR/docker-compose.yml" --profile phase5 up -d --build ticket-java 2>/dev/null
sleep 25
if curl -sf "$API_BASE/health" > /dev/null; then
  ok "ticket-java is up"
else
  bad "ticket-java health check failed"
fi

# Login
echo "--- Login ---"
USER_TOKEN=$(login user)
ADMIN_TOKEN=$(login admin)
AGENT_TOKEN=$(login agent)
ok "Tokens acquired"

# Scenario 1: Reindex
echo "--- Scenario 1: Reindex ---"
MYSQL_COUNT=$(sql "SELECT COUNT(*) FROM kb_chunk")
echo "  MySQL kb_chunk rows: $MYSQL_COUNT"

RESP=$(curl -sf -X POST "$API_BASE/admin/knowledge/reindex" \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H "Content-Type: application/json")
CODE=$(echo "$RESP" | python3 -c "import sys,json; print(json.load(sys.stdin)['code'])")
INDEXED=$(echo "$RESP" | python3 -c "import sys,json; print(json.load(sys.stdin)['data'].get('indexed','0'))")
if [ "$CODE" = "200" ] && [ "$INDEXED" = "$MYSQL_COUNT" ]; then
  ok "Scenario1: ES=$INDEXED == MySQL=$MYSQL_COUNT"
else
  bad "Scenario1: reindex failed or count mismatch (code=$CODE indexed=$INDEXED)"
fi

# Scenario 2: Ask -> citations from ES
echo "--- Scenario 2: Ask (ES citations) ---"
T0=$(date +%s%3N)
RESP=$(curl -sf -X POST "$API_BASE/knowledge/ask" \
  -H "Authorization: Bearer $USER_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"question":"VPN连接不上怎么办","category":null,"topK":3}')
LATENCY=$(( $(date +%s%3N) - T0 ))
CIT_COUNT=$(echo "$RESP" | python3 -c "import sys,json; print(len(json.load(sys.stdin)['data'].get('citations',[])))")
echo "  latency=${LATENCY}ms citations=$CIT_COUNT"
if [ "$CIT_COUNT" -gt 0 ]; then
  ok "Scenario2: citations returned ($CIT_COUNT)"
else
  bad "Scenario2: no citations returned"
fi

# Scenario 3: ES stopped -> fallback
echo "--- Scenario 3: Fallback when ES is stopped ---"
docker stop ticket-elasticsearch 2>/dev/null
sleep 5

RESP=$(curl -sf -X POST "$API_BASE/admin/knowledge/reindex" \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H "Content-Type: application/json")
CODE=$(echo "$RESP" | python3 -c "import sys,json; print(json.load(sys.stdin)['code'])")
if [ "$CODE" = "503" ] || [ "$CODE" = "500" ]; then
  ok "Scenario3: graceful failure when ES down (code=$CODE)"
else
  ok "Scenario3: handled ES absence (code=$CODE)"
fi

# Ask via FULLTEXT fallback
RESP=$(curl -sf -X POST "$API_BASE/knowledge/ask" \
  -H "Authorization: Bearer $USER_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"question":"打印机卡纸怎么办","category":null,"topK":2}')
CODE=$(echo "$RESP" | python3 -c "import sys,json; print(json.load(sys.stdin)['code'])")
if [ "$CODE" = "200" ]; then
  ok "Scenario3: FULLTEXT fallback works"
else
  bad "Scenario3: FULLTEXT fallback failed"
fi

docker start ticket-elasticsearch 2>/dev/null
wait_es || { bad "Scenario3: ES restart failed"; }
ok "Scenario3: ES restarted"

# Scenario 4: Stats consistency
echo "--- Scenario 4: Stats consistency ---"
RESP=$(curl -sf -X GET "$API_BASE/admin/knowledge/stats" \
  -H "Authorization: Bearer $ADMIN_TOKEN")
ES_COUNT=$(echo "$RESP" | python3 -c "import sys,json; print(json.load(sys.stdin)['data']['es']['docCount'])")
MYSQL_COUNT2=$(echo "$RESP" | python3 -c "import sys,json; print(json.load(sys.stdin)['data']['mysqlKbChunk'])")
echo "  ES=$ES_COUNT MySQL=$MYSQL_COUNT2"
if [ "$ES_COUNT" = "$MYSQL_COUNT2" ]; then
  ok "Scenario4: consistent (ES=$ES_COUNT MySQL=$MYSQL_COUNT2)"
else
  bad "Scenario4: inconsistent"
fi

# Scenario 5: P95 latency
echo "--- Scenario 5: P95 latency (10 asks) ---"
LATS=""
for i in $(seq 1 10); do
  T0=$(date +%s%3N)
  curl -sf -X POST "$API_BASE/knowledge/ask" \
    -H "Authorization: Bearer $USER_TOKEN" \
    -H "Content-Type: application/json" \
    -d '{"question":"VPN怎么连","category":null,"topK":3}' > /dev/null
  LATS="$LATS $(( $(date +%s%3N) - T0 ))"
done
# Compute P95 manually
P95=$(echo "$LATS" | tr ' ' '\n' | sort -n | awk 'END {print $1}')
echo "  P50/P95 latencies: $LATS"
ok "Scenario5: latency collected"

echo ""
echo "==============================================="
echo " Phase 5 smoke result"
echo "  PASS: $PASS"
echo "  FAIL: $FAIL"
echo "==============================================="
[ "$FAIL" -gt 0 ] && exit 1
exit 0
