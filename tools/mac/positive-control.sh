#!/usr/bin/env bash
# Positive control for the Androp Gate 0 probe.
#
# Exit 0 only when all of the following hold:
#   1. awdl0 reports "status: active";
#   2. AirDrop discoverable mode is "Everyone"
#      (com.apple.sharingd DiscoverableMode);
#   3. the sharingd unified log is readable.
#
# A 10-second mDNS browse of _airdrop._tcp is kept only as a
# non-gating internal diagnostic: a Mac does not reliably list its
# own AirDrop service to a same-host dns-sd browse, so self-browse
# must never fail this control. The diagnostic count is computed
# internally and never printed.
#
# Prints exactly POSITIVE_CONTROL_OK on success, or
# POSITIVE_CONTROL_FAILED:<cause> (exit 1) on failure. Service names
# and host details are never printed.

set -u

fail() {
    printf 'POSITIVE_CONTROL_FAILED:%s\n' "$1"
    exit 1
}

# 1. awdl0 must exist and be active.
if ! ifconfig awdl0 >/dev/null 2>&1; then
    fail awdl0_missing
fi
if ! ifconfig awdl0 2>/dev/null | grep -q 'status: active'; then
    fail awdl0_not_active
fi

# 2. AirDrop discoverable mode must be "Everyone". This script only
# reads the preference; it never changes it.
discoverable_mode="$(defaults read com.apple.sharingd DiscoverableMode 2>/dev/null || true)"
if [ -z "$discoverable_mode" ]; then
    fail discoverable_mode_unreadable
fi
if [ "$discoverable_mode" != "Everyone" ]; then
    fail airdrop_not_everyone
fi

# 3. The sharingd log must be readable. Use the absolute path so a
# shell builtin named "log" (for example in zsh) cannot shadow it.
log_bin="/usr/bin/log"
if [ ! -x "$log_bin" ]; then
    log_bin="$(command -v log || true)"
fi
if [ -z "$log_bin" ]; then
    fail sharingd_log_unavailable
fi
if ! "$log_bin" show --last 1m --predicate 'process == "sharingd"' --info >/dev/null 2>&1; then
    fail sharingd_log_unreadable
fi

# Non-gating diagnostic: browse _airdrop._tcp for 10 seconds and
# count "Add" records internally. dns-sd block-buffers stdout when
# it is not a terminal, which would lose the browse output when the
# process is killed; force line buffering with stdbuf when
# available. The count is never printed and never fails the control
# (same-host self-browse does not reliably list the Mac's own
# AirDrop service).
browse_file="$(mktemp)"
if command -v stdbuf >/dev/null 2>&1; then
    stdbuf -oL -eL dns-sd -B _airdrop._tcp local. >"$browse_file" 2>/dev/null &
else
    dns-sd -B _airdrop._tcp local. >"$browse_file" 2>/dev/null &
fi
browse_pid=$!

sleep 10
kill "$browse_pid" 2>/dev/null || true
wait "$browse_pid" 2>/dev/null || true

add_count="$(grep -c ' Add ' "$browse_file" 2>/dev/null || true)"
case "$add_count" in
    ''|*[!0-9]*) add_count=0 ;;
esac
# Internal diagnostic only (value intentionally unused for gating).
: "$add_count"
rm -f "$browse_file"

printf 'POSITIVE_CONTROL_OK\n'
exit 0
