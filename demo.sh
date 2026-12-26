#!/usr/bin/env bash
# Scripted demo: one event, one healthy and one flaky customer endpoint, retries, then idempotent re-post.
# Needs the stack from `docker compose up --build -d`.
set -euo pipefail

API_KEY=demo-key
SUBSCRIPTIONS=http://localhost:8082
EVENTS=http://localhost:8081
DELIVERIES=http://localhost:8083
RECEIVER=http://localhost:8090

CUSTOMER="cust_demo_$(date +%s)"
IDEM_KEY="idem-$(date +%s)"

fail() {
  echo "DEMO FAILED: $*" >&2
  exit 1
}

json_field() {
  grep -o "\"$1\":\"[^\"]*\"" | head -1 | cut -d'"' -f4
}

count() {
  grep -o "$1" | wc -l | tr -d ' '
}

api() {
  curl -fsS -H "X-Api-Key: $API_KEY" "$@"
}

wait_for() {
  local description=$1 timeout=$2
  shift 2
  local deadline=$((SECONDS + timeout))
  until "$@"; do
    [ "$SECONDS" -lt "$deadline" ] || fail "timed out waiting for: $description"
    sleep 1
  done
}

list() {
  api "$DELIVERIES/deliveries?eventId=$EVENT_ID"
}

one_delivered_one_retrying() {
  local body
  body=$(list)
  [ "$(echo "$body" | count '"status":"DELIVERED"')" = 1 ] &&
    echo "$body" | grep -Eq '"status":"PENDING","attemptCount":[1-9]'
}

both_delivered() {
  [ "$(list | count '"status":"DELIVERED"')" = 2 ]
}

echo "== Flaky receiver switched on (fails with 500)"
curl -fsS -X POST "$RECEIVER/admin/flaky?fail=true"

echo "== Creating subscriptions for $CUSTOMER"
create_subscription() {
  api -X POST "$SUBSCRIPTIONS/subscriptions" -H 'Content-Type: application/json' \
    -d "{\"customerId\":\"$CUSTOMER\",\"url\":\"$1\",\"eventTypes\":[\"transfer.completed\"]}"
}
OK_SECRET=$(create_subscription http://demo-receiver:8090/hook/ok | json_field secret)
FLAKY_SECRET=$(create_subscription http://demo-receiver:8090/hook/flaky | json_field secret)
[ -n "$OK_SECRET" ] && [ -n "$FLAKY_SECRET" ] || fail "no secret returned"
curl -fsS -X PUT "$RECEIVER/admin/secrets/ok" -H 'Content-Type: text/plain' -d "$OK_SECRET"
curl -fsS -X PUT "$RECEIVER/admin/secrets/flaky" -H 'Content-Type: text/plain' -d "$FLAKY_SECRET"

EVENT_JSON="{\"type\":\"transfer.completed\",\"customerId\":\"$CUSTOMER\",\"payload\":{\"transferId\":\"t_1\",\"amount\":\"100.00\",\"currency\":\"EUR\"}}"

echo "== Posting one transfer.completed event"
EVENT_ID=$(api -X POST "$EVENTS/events" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $IDEM_KEY" -d "$EVENT_JSON" | json_field id)
[ -n "$EVENT_ID" ] || fail "no event id returned"
echo "event id: $EVENT_ID"

echo "== Waiting for one delivered and one retrying delivery"
wait_for "one DELIVERED and one retrying delivery" 60 one_delivered_one_retrying
list
echo

echo "== Switching the flaky receiver off"
curl -fsS -X POST "$RECEIVER/admin/flaky?fail=false"

echo "== Waiting for both deliveries to be delivered"
wait_for "both deliveries DELIVERED" 120 both_delivered
list
echo

echo "== Attempt history"
FLAKY_ATTEMPTS=0
for id in $(list | grep -o '"id":"[^"]*"' | cut -d'"' -f4); do
  detail=$(api "$DELIVERIES/deliveries/$id")
  echo "$detail"
  if echo "$detail" | grep -q 'hook/flaky'; then
    FLAKY_ATTEMPTS=$(echo "$detail" | grep -o '"attemptCount":[0-9]*' | cut -d: -f2)
  fi
done
[ "$FLAKY_ATTEMPTS" -gt 1 ] || fail "flaky delivery should have more than one attempt, has $FLAKY_ATTEMPTS"

echo "== Posting the same event again with the same Idempotency-Key"
RESPONSE=$(curl -sS -w '\n%{http_code}' -X POST "$EVENTS/events" -H "X-Api-Key: $API_KEY" \
  -H 'Content-Type: application/json' -H "Idempotency-Key: $IDEM_KEY" -d "$EVENT_JSON")
STATUS=$(echo "$RESPONSE" | tail -1)
[ "$STATUS" = 200 ] || fail "expected 200 for repeated key, got $STATUS"
[ "$(echo "$RESPONSE" | head -1 | json_field id)" = "$EVENT_ID" ] || fail "repeated key returned another event id"
sleep 2
[ "$(list | count '"eventId"')" = 2 ] || fail "repeated event created a new delivery"

echo "DEMO OK"
