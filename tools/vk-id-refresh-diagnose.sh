#!/usr/bin/env bash
# Anonymized VK ID refresh diagnostic for a dedicated test account.
# Does not publish posts, does not upload media, and must not be pointed at production tokens.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

if [[ "${POSTS_VK_DIAG_TEST_ACCOUNT:-}" != "true" && "${POSTS_VK_DIAG_TEST_ACCOUNT:-}" != "1" ]]; then
  echo "Set POSTS_VK_DIAG_TEST_ACCOUNT=true and use a dedicated test VK ID account." >&2
  exit 1
fi

cd "$ROOT/backend"
exec ./gradlew :libs:security:vkIdRefreshDiagnostic --quiet --args="$*"
