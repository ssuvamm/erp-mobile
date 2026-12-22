#!/usr/bin/env bash
# Fill the throwaway test site with made-up data. See compose.yml.
set -euo pipefail
cd "$(dirname "$0")"
MSYS_NO_PATHCONV=1 docker compose -p erp-mobile-test exec -T web env/bin/python - < seed.py
