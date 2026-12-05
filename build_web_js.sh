#!/usr/bin/env bash
# Rebuilds the web JS (markdown editor bundle) for cqrs_state_synchronization/web_interface.
# Works from any directory. Delegates to web_interface/rebuild_markdown.sh.
set -euo pipefail

exec bash "$(dirname "$0")/cqrs_state_synchronization/web_interface/rebuild_markdown.sh"
