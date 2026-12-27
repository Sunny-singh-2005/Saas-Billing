#!/usr/bin/env bash
# End-to-end check of a running stack. Needs curl and jq.
set -euo pipefail
set -a; source .env; set +a
json='Content-Type: application/json'
tag=$(date +%s)

curl -fsS localhost:8081/api/signup -H "$json" -d "{\"companyName\":\"Acme $tag\",\"domain\":\"acme$tag.com\",\"email\":\"admin@acme$tag.com\",\"password\":\"secret123\"}" >/dev/null
token=$(curl -fsS localhost:8081/api/auth/login -H "$json" -d "{\"email\":\"admin@acme$tag.com\",\"password\":\"secret123\"}" | jq -r .data.token)
auth="Authorization: Bearer $token"
plan=$(curl -fsS localhost:8082/api/plans -H "$json" -H "$auth" -H "X-Platform-Key: $PLATFORM_ADMIN_KEY" -d "{\"name\":\"Pro $tag\",\"price\":49.99,\"billingCycle\":\"MONTHLY\"}" | jq -r .id)
sub=$(curl -fsS localhost:8084/api/subscriptions -H "$json" -H "$auth" -d "{\"planId\":\"$plan\"}" | jq -r .id)

for _ in $(seq 1 30); do
  status=$(curl -fsS "localhost:8084/api/subscriptions/$sub" -H "$auth" | jq -r .status)
  [ "$status" = ACTIVE ] && { echo "OK: subscription $sub is ACTIVE"; exit 0; }
  sleep 2
done
echo "FAILED: status is $status"; exit 1
