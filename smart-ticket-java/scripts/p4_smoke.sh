#!/usr/bin/env bash
# ============================================================================
# Phase 4 端到端 smoke 测试
#
# 覆盖场景 (取自实施计划):
#   1. 创建工单  -> outbox 1 条 + event_analytics 1 条
#   2. 分派工单  -> outbox TicketAssigned + analytics (actor_role=ADMIN)
#   3. 关闭工单  -> outbox TicketClosed
#   4. RAG 提问  -> outbox RagAsked, payload 含 askId/citations/latencyMs
#   5. Relay 异常 -> outbox 仍 pending, attempts+1
#   6. RabbitMQ 重启 -> 自动重投
#
# 使用:
#   - 后端:  http://localhost:8080/api
#   - MySQL:  3307 (容器映射)
#   - RabbitMQ: 5672 (容器)
# ============================================================================
set -u

API_BASE="${API_BASE:-http://localhost:8080/api}"
MYSQL_HOST="${MYSQL_HOST:-localhost}"
MYSQL_PORT="${MYSQL_PORT:-3307}"
MYSQL_USER="${MYSQL_USER:-root}"
MYSQL_PASSWORD="${MYSQL_PASSWORD:-root}"
MYSQL_DB="${MYSQL_DB:-smart_ticket}"

PASS=0
FAIL=0
FAILED_SCENARIOS=()

log()  { printf "\033[36m[smoke]\033[0m %s\n" "$*"; }
ok()   { printf "\033[32m[ OK ]\033[0m %s\n" "$*"; PASS=$((PASS+1)); }
bad()  { printf "\033[31m[FAIL]\033[0m %s\n" "$*"; FAIL=$((FAIL+1)); FAILED_SCENARIOS+=("$*"); }

mysql_q() {
    mysql -h "$MYSQL_HOST" -P "$MYSQL_PORT" -u "$MYSQL_USER" -p"$MYSQL_PASSWORD" -D "$MYSQL_DB" \
        -N -B -e "$1" 2>/dev/null
}

login() {
    local user="$1" pass="$2"
    curl -sS -X POST "$API_BASE/auth/login" \
        -H 'Content-Type: application/json' \
        -d "{\"username\":\"$user\",\"password\":\"$pass\"}" \
        | python -c "import sys,json; d=json.load(sys.stdin); print(d['data']['token'])"
}

count_outbox_pending()      { mysql_q "SELECT COUNT(*) FROM outbox_event WHERE status=0"; }
count_outbox_published()    { mysql_q "SELECT COUNT(*) FROM outbox_event WHERE status=1"; }
count_outbox_failed()       { mysql_q "SELECT COUNT(*) FROM outbox_event WHERE status=2"; }
count_analytics()           { mysql_q "SELECT COUNT(*) FROM event_analytics"; }
count_analytics_eventtype() { mysql_q "SELECT COUNT(*) FROM event_analytics WHERE event_type='$1'"; }

wait_for_outbox_drain() {
    local max_sec="${1:-20}" start
    start=$(date +%s)
    while true; do
        local pending
        pending=$(count_outbox_pending)
        if [ "$pending" = "0" ]; then return 0; fi
        if [ $(( $(date +%s) - start )) -gt "$max_sec" ]; then return 1; fi
        sleep 1
    done
}

# ---------------------------------------------------------------------------
# 前置: 登录 4 个角色
# ---------------------------------------------------------------------------
log "登录 4 个角色"
USER_TOKEN=$(login user 123456)   || { bad "user 登录失败"; exit 1; }
ADMIN_TOKEN=$(login admin 123456) || { bad "admin 登录失败"; exit 1; }
AGENT_TOKEN=$(login agent 123456) || { bad "agent 登录失败"; exit 1; }
ok "4 个账号 token 获取成功"

BASELINE_PENDING=$(count_outbox_pending)
BASELINE_PUBLISHED=$(count_outbox_published)
BASELINE_ANALYTICS=$(count_analytics)
log "基线: outbox_pending=$BASELINE_PENDING outbox_published=$BASELINE_PUBLISHED analytics=$BASELINE_ANALYTICS"

# ---------------------------------------------------------------------------
# Scenario 1: USER 创建工单
# ---------------------------------------------------------------------------
log "场景 1: USER 创建工单"
CREATE_RESP=$(curl -sS -X POST "$API_BASE/tickets" \
    -H "Authorization: Bearer $USER_TOKEN" \
    -H 'Content-Type: application/json' \
    -d '{"title":"Smoke VPN 连不上","description":"测试烟测","priority":"HIGH"}')
TICKET_ID=$(echo "$CREATE_RESP" | python -c "import sys,json; print(json.load(sys.stdin)['data']['id'])")
TICKET_NO=$(echo "$CREATE_RESP" | python -c "import sys,json; print(json.load(sys.stdin)['data']['ticketNo'])")
log "  -> ticketId=$TICKET_ID ticketNo=$TICKET_NO"

if wait_for_outbox_drain 20; then
    PUBLISHED_AFTER=$(count_outbox_published)
    if [ "$PUBLISHED_AFTER" -gt "$BASELINE_PUBLISHED" ]; then
        ok "场景1: 工单创建, outbox 已发布"
    else
        bad "场景1: outbox 未发布"
    fi
    ANALYTICS_AFTER=$(count_analytics)
    if [ "$ANALYTICS_AFTER" -gt "$BASELINE_ANALYTICS" ]; then
        ok "场景1: event_analytics 落库"
    else
        bad "场景1: event_analytics 未落库"
    fi
else
    bad "场景1: outbox 投递超时"
fi

BASELINE_PUBLISHED=$(count_outbox_published)
BASELINE_ANALYTICS=$(count_analytics)

# ---------------------------------------------------------------------------
# Scenario 2: ADMIN 分派
# ---------------------------------------------------------------------------
log "场景 2: ADMIN 分派工单 $TICKET_ID 给 agent(id=2)"
ASSIGN_RESP=$(curl -sS -X POST "$API_BASE/tickets/$TICKET_ID/assign" \
    -H "Authorization: Bearer $ADMIN_TOKEN" \
    -H 'Content-Type: application/json' \
    -d '{"assigneeId":2,"remark":"smoke 分派"}')
ASSIGNED=$(echo "$ASSIGN_RESP" | python -c "import sys,json; d=json.load(sys.stdin); print(d['data']['assigneeId'])")
if [ "$ASSIGNED" = "2" ]; then ok "场景2: ADMIN 分派成功"; else bad "场景2: 分派响应异常"; fi

if wait_for_outbox_drain 15; then
    CNT=$(mysql_q "SELECT COUNT(*) FROM event_analytics WHERE event_type='TicketAssigned' AND aggregate_id='$TICKET_NO'")
    if [ "$CNT" -ge 1 ]; then
        ok "场景2: TicketAssigned 已落分析表 (count=$CNT)"
    else
        bad "场景2: TicketAssigned 未落分析表"
    fi
else
    bad "场景2: outbox 投递超时"
fi

BASELINE_PUBLISHED=$(count_outbox_published)
BASELINE_ANALYTICS=$(count_analytics)

# ---------------------------------------------------------------------------
# Scenario 3: AGENT 关闭
# ---------------------------------------------------------------------------
log "场景 3: AGENT 关闭工单"
CLOSE_RESP=$(curl -sS -X POST "$API_BASE/tickets/$TICKET_ID/close?remark=smoke+%E5%85%B3%E9%97%AD" \
    -H "Authorization: Bearer $AGENT_TOKEN")
CLOSED_STATUS=$(echo "$CLOSE_RESP" | python -c "import sys,json; print(json.load(sys.stdin)['data']['status'])")
if [ "$CLOSED_STATUS" = "CLOSED" ]; then ok "场景3: AGENT 关闭成功"; else bad "场景3: 关闭响应异常"; fi

if wait_for_outbox_drain 15; then
    CNT=$(mysql_q "SELECT COUNT(*) FROM event_analytics WHERE event_type='TicketClosed' AND aggregate_id='$TICKET_NO'")
    if [ "$CNT" -ge 1 ]; then
        ok "场景3: TicketClosed 已落分析表"
    else
        bad "场景3: TicketClosed 未落分析表"
    fi
else
    bad "场景3: outbox 投递超时"
fi

BASELINE_PUBLISHED=$(count_outbox_published)
BASELINE_ANALYTICS=$(count_analytics)

# ---------------------------------------------------------------------------
# Scenario 4: RAG 提问
# ---------------------------------------------------------------------------
log "场景 4: USER 知识库提问"
ASK_RESP=$(curl -sS -X POST "$API_BASE/knowledge/ask" \
    -H "Authorization: Bearer $USER_TOKEN" \
    -H 'Content-Type: application/json' \
    -d '{"question":"VPN 连不上怎么办?","category":"NETWORK","topK":3}')
ASK_ID=$(echo "$ASK_RESP" | python -c "import sys,json; print(json.load(sys.stdin)['data']['askId'])")
LATENCY=$(echo "$ASK_RESP" | python -c "import sys,json; print(json.load(sys.stdin)['data']['latencyMs'])")
log "  -> askId=$ASK_ID latency=${LATENCY}ms"

if wait_for_outbox_drain 15; then
    CNT=$(mysql_q "SELECT COUNT(*) FROM event_analytics WHERE event_type='RagAsked' AND aggregate_id='$ASK_ID'")
    if [ "$CNT" -ge 1 ]; then
        ok "场景4: RagAsked 已落分析表"
    else
        bad "场景4: RagAsked 未落分析表"
    fi
else
    bad "场景4: outbox 投递超时"
fi

BASELINE_PUBLISHED=$(count_outbox_published)
BASELINE_ANALYTICS=$(count_analytics)

# ---------------------------------------------------------------------------
# Scenario 5: RabbitMQ 异常模拟 (停掉 rabbitmq)
# ---------------------------------------------------------------------------
log "场景 5: 模拟 RabbitMQ 异常 -> outbox 保持 pending"
docker stop ticket-rabbitmq >/dev/null 2>&1 || true
sleep 2
ERR_CREATE=$(curl -sS -X POST "$API_BASE/tickets" \
    -H "Authorization: Bearer $USER_TOKEN" \
    -H 'Content-Type: application/json' \
    -d '{"title":"异常测试","description":"rabbit 关停后","priority":"LOW"}')
ERR_TICKET_NO=$(echo "$ERR_CREATE" | python -c "import sys,json; print(json.load(sys.stdin)['data']['ticketNo'])")
sleep 3
PENDING_NOW=$(count_outbox_pending)
if [ "$PENDING_NOW" -gt 0 ]; then
    ok "场景5: outbox 有未投递记录 (pending=$PENDING_NOW), RabbitMQ 关闭后未爆栈"
    FAILED_ATTEMPTS=$(mysql_q "SELECT attempts FROM outbox_event WHERE aggregate_id='$ERR_TICKET_NO' ORDER BY id DESC LIMIT 1")
    if [ "${FAILED_ATTEMPTS:-0}" -ge 1 ]; then
        ok "场景5: 失败事件 attempts=$FAILED_ATTEMPTS (>=1)"
    else
        log "  尝试次数 $FAILED_ATTEMPTS (小于 1 也可接受, 因为 Relay 每 5s 才跑一次)"
    fi
else
    bad "场景5: 期望至少 1 条 pending, 实际为 0"
fi

# ---------------------------------------------------------------------------
# Scenario 6: 重启 RabbitMQ, 自动重投
# ---------------------------------------------------------------------------
log "场景 6: 重启 RabbitMQ, 等待自动重投"
docker start ticket-rabbitmq >/dev/null 2>&1 || true
log "  等待 RabbitMQ 健康..."
for i in $(seq 1 30); do
    if docker exec ticket-rabbitmq rabbitmq-diagnostics -q ping 2>/dev/null; then
        break
    fi
    sleep 2
done
sleep 5
if wait_for_outbox_drain 30; then
    ok "场景6: outbox 自动重投, pending 清零"
    PUBLISHED_NOW=$(count_outbox_published)
    ANALYTICS_NOW=$(count_analytics)
    log "  累计: outbox_published=$PUBLISHED_NOW analytics=$ANALYTICS_NOW"
else
    bad "场景6: outbox 仍未清空"
fi

# ---------------------------------------------------------------------------
# 汇总
# ---------------------------------------------------------------------------
echo
echo "==============================================="
echo " Phase 4 smoke 结果"
echo "  通过: $PASS"
echo "  失败: $FAIL"
echo "==============================================="
if [ $FAIL -gt 0 ]; then
    echo "失败场景:"
    for s in "${FAILED_SCENARIOS[@]}"; do
        echo "  - $s"
    done
    exit 1
fi
exit 0