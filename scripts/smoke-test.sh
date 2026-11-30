#!/usr/bin/env bash
# Quick end-to-end check for macOS/Linux/Git Bash. Needs curl and jq. Start both services first.
set -euo pipefail
IDENTITY=http://localhost:8081
CHAT=http://localhost:8082
S=$(date +%s)
A="alice_$S"; B="bob_$S"

post() { # url json [token]
  if [ -n "${3:-}" ]; then
    curl -sS -X POST "$1" -H "Content-Type: application/json" -H "Authorization: Bearer $3" -d "$2"
  else
    curl -sS -X POST "$1" -H "Content-Type: application/json" -d "$2"
  fi
}

post "$IDENTITY/api/auth/register" "{\"username\":\"$A\",\"email\":\"$A@example.com\",\"password\":\"alice-password-1\"}" >/dev/null
post "$IDENTITY/api/auth/register" "{\"username\":\"$B\",\"email\":\"$B@example.com\",\"password\":\"bob-password-1\"}" >/dev/null
ALICE=$(post "$IDENTITY/api/auth/login" "{\"username\":\"$A\",\"password\":\"alice-password-1\"}")
BOB=$(post "$IDENTITY/api/auth/login" "{\"username\":\"$B\",\"password\":\"bob-password-1\"}")
AT=$(echo "$ALICE" | jq -r .accessToken); BT=$(echo "$BOB" | jq -r .accessToken); BID=$(echo "$BOB" | jq -r .userId)

CONV=$(post "$CHAT/api/conversations/private" "{\"targetUserId\":\"$BID\"}" "$AT" | jq -r .id)
CMID=$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)
M1=$(post "$CHAT/api/messages" "{\"clientMessageId\":\"$CMID\",\"conversationId\":\"$CONV\",\"content\":\"hello\"}" "$AT" | jq -r .messageId)
M2=$(post "$CHAT/api/messages" "{\"clientMessageId\":\"$CMID\",\"conversationId\":\"$CONV\",\"content\":\"hello\"}" "$AT" | jq -r .messageId)
[ "$M1" = "$M2" ] || { echo "FAIL: retry created a second message"; exit 1; }
N=$(curl -sS "$CHAT/api/conversations/$CONV/messages?after=0" -H "Authorization: Bearer $BT" | jq '.messages | length')
[ "$N" = "1" ] || { echo "FAIL: expected 1 message, got $N"; exit 1; }
echo "OK: registered, logged in, private chat created, retry was idempotent, history returned 1 message."
