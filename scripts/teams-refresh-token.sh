#!/usr/bin/env bash
# Creates a Microsoft refresh token for the Teams connector and stores it in Vault as TEAMS_REFRESH_TOKEN.
#
# Run it yourself in a terminal: it needs your Vault login (browser) and the sign-in of the shared user
# connectors-workinggroup. Tenant id, client id and client secret are read from the same Vault entry
# (MAIL_TENANT_ID, MAIL_CLIENT_ID, MAIL_CLIENT_SECRET). Tokens and the secret only pass through variables
# and pipes of this script; nothing secret is printed.
#
# Prerequisites on the app registration: Web redirect URI http://localhost, and the delegated permissions
# offline_access, User.Read, Chat.ReadWrite, ChannelMessage.Send and ChannelMessage.Read.All with admin consent.
# Every requested scope must already have admin consent: a missing one makes the sign-in ask for admin approval.
set -euo pipefail

export VAULT_ADDR="${VAULT_ADDR:-https://vault.int.camunda.com/}"
MOUNT="${CONNECTOR_SECRETS_MOUNT:-secret}"
VAULT_PATH="${CONNECTOR_SECRETS_PATH:-products/connectors/local-testing}"
GROUP="${TEAMS_VAULT_GROUP:-microsoft}"
REDIRECT_URI="${TEAMS_REDIRECT_URI:-http://localhost}"
SCOPE="${TEAMS_SCOPE:-offline_access User.Read Chat.ReadWrite ChannelMessage.Send ChannelMessage.Read.All}"
TARGET_KEY="TEAMS_REFRESH_TOKEN"

for tool in vault jq curl; do
  command -v "$tool" >/dev/null || { echo "Missing tool: $tool" >&2; exit 1; }
done

echo "Logging in to $VAULT_ADDR (browser opens)..." >&2
VAULT_TOKEN="$(vault login -method=oidc -no-store -token-only)"
export VAULT_TOKEN

entry="$(vault kv get -format=json -mount="$MOUNT" "$VAULT_PATH/$GROUP")"
pick() { printf '%s' "$entry" | jq -r --arg k "$1" '.data.data | to_entries[] | select((.key | ascii_upcase) == $k) | .value' | head -n1; }
TENANT_ID="$(pick MAIL_TENANT_ID)"
CLIENT_ID="$(pick MAIL_CLIENT_ID)"
CLIENT_SECRET="$(pick MAIL_CLIENT_SECRET)"
unset entry
for v in TENANT_ID CLIENT_ID CLIENT_SECRET; do
  [ -n "${!v}" ] || { echo "Missing MAIL_$v in $MOUNT/$VAULT_PATH/$GROUP" >&2; exit 1; }
done

enc() { jq -rn --arg v "$1" '$v | @uri'; }
SIGNIN="https://login.microsoftonline.com/$TENANT_ID/oauth2/v2.0/authorize?client_id=$CLIENT_ID&response_type=code&redirect_uri=$(enc "$REDIRECT_URI")&response_mode=query&scope=$(enc "$SCOPE")"

echo "Sign in as connectors-workinggroup (with its TOTP). The browser then ends on a page that does not load: copy its address." >&2
if command -v xdg-open >/dev/null; then xdg-open "$SIGNIN" >/dev/null 2>&1 &
elif command -v open >/dev/null; then open "$SIGNIN" >/dev/null 2>&1 &
else echo "Open this URL: $SIGNIN" >&2; fi
printf 'Paste the address here: ' >&2
read -rs pasted
echo >&2

CODE="$(printf '%s' "$pasted" | sed -nE 's/.*[?&]code=([^&#]+).*/\1/p')"
[ -n "$CODE" ] || CODE="$pasted"
[ -n "$CODE" ] || { echo "No code found." >&2; exit 1; }

response="$(
  CID="$CLIENT_ID" CSEC="$CLIENT_SECRET" CODE_VALUE="$CODE" RURI="$REDIRECT_URI" SC="$SCOPE" \
  jq -rn '"client_id=\(env.CID|@uri)&client_secret=\(env.CSEC|@uri)&grant_type=authorization_code&code=\(env.CODE_VALUE)&redirect_uri=\(env.RURI|@uri)&scope=\(env.SC|@uri)"' \
  | curl -sS -X POST "https://login.microsoftonline.com/$TENANT_ID/oauth2/v2.0/token" \
      -H 'Content-Type: application/x-www-form-urlencoded' --data-binary @-
)"
unset CLIENT_SECRET

REFRESH_TOKEN="$(printf '%s' "$response" | jq -r '.refresh_token // empty')"
if [ -z "$REFRESH_TOKEN" ]; then
  echo "Microsoft did not return a refresh token:" >&2
  printf '%s' "$response" | jq -r '[.error, .error_description] | map(select(. != null)) | join(": ")' >&2
  exit 1
fi

if ! out="$(printf '%s' "$REFRESH_TOKEN" | vault kv patch -mount="$MOUNT" "$VAULT_PATH/$GROUP" "$TARGET_KEY=-" 2>&1)"; then
  echo "$out" >&2
  exit 1
fi
unset REFRESH_TOKEN response VAULT_TOKEN

echo "Saved $TARGET_KEY in Vault. Restart the runtime. The token expires after about 90 days: run this script again to renew it." >&2
