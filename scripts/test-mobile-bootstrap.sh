#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

prop() {
  awk -F= -v k="$1" '
    $1 == k {
      v = $0
      sub(/^[^=]*=/, "", v)
      gsub(/^[[:space:]]+|[[:space:]]+$/, "", v)
      gsub(/^"|"$/, "", v)
      print v
    }
  ' local.properties
}

require_value() {
  local name="$1"
  local value="$2"

  if [ -z "$value" ]; then
    printf 'Missing %s in local.properties\n' "$name" >&2
    exit 1
  fi
}

SUPABASE_URL="$(prop SUPABASE_URL)"
SUPABASE_KEY="$(prop SUPABASE_PUBLISHABLE_KEY)"
ROLF_API_BASE_URL="$(prop ROLF_API_BASE_URL)"

require_value "SUPABASE_URL" "$SUPABASE_URL"
require_value "SUPABASE_PUBLISHABLE_KEY" "$SUPABASE_KEY"
require_value "ROLF_API_BASE_URL" "$ROLF_API_BASE_URL"

printf 'Testing against: %s\n' "$ROLF_API_BASE_URL"

read -r -p "Staff email: " STAFF_EMAIL
read -r -s -p "Staff password: " STAFF_PASSWORD
printf '\n'

AUTH_BODY="$(
  STAFF_EMAIL="$STAFF_EMAIL" STAFF_PASSWORD="$STAFF_PASSWORD" python3 -c \
    'import json, os; print(json.dumps({"email": os.environ["STAFF_EMAIL"], "password": os.environ["STAFF_PASSWORD"]}))'
)"

TOKEN_JSON="$(
  curl -sS -X POST "$SUPABASE_URL/auth/v1/token?grant_type=password" \
    -H "apikey: $SUPABASE_KEY" \
    -H "Content-Type: application/json" \
    -d "$AUTH_BODY"
)"

ACCESS_TOKEN="$(
  printf '%s' "$TOKEN_JSON" | python3 -c \
    'import json, sys; print(json.load(sys.stdin).get("access_token", ""))' 2>/dev/null || true
)"

if [ -z "$ACCESS_TOKEN" ]; then
  printf 'Login failed or Supabase returned an unexpected response:\n'
  printf '%s\n' "$TOKEN_JSON"
  exit 1
fi

curl -i -X POST "$ROLF_API_BASE_URL/api/mobile/v1/bootstrap" \
  -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"device_installation_id":"probe","device_label":"probe","app_version":"0.1.0"}'

