#!/usr/bin/env bash
# Session capture for the Androp Gate 0 probe.
#
# Records an mDNS browse of _airdrop._tcp and a stream of the
# sharingd unified log into the given output directory until
# Ctrl-C. No credentials are read or written.
#
# Usage: capture-session.sh <output-dir>
# Produces <output-dir>/mdns-browse.log and
# <output-dir>/sharingd.log (both appended to, with a header line
# per run).

set -u

if [ "$#" -ne 1 ]; then
    printf 'Usage: %s <output-dir>\n' "$0" >&2
    exit 2
fi

out_dir="$1"
if ! mkdir -p "$out_dir"; then
    printf 'capture-session: cannot create output directory: %s\n' "$out_dir" >&2
    exit 1
fi

mdns_file="$out_dir/mdns-browse.log"
sharingd_file="$out_dir/sharingd.log"

# dns-sd block-buffers stdout when it is not a terminal; force line
# buffering with stdbuf when available so records are not lost.
dns_sd_cmd=(dns-sd -B _airdrop._tcp local.)
if command -v stdbuf >/dev/null 2>&1; then
    dns_sd_cmd=(stdbuf -oL -eL dns-sd -B _airdrop._tcp local.)
fi

# Use the absolute path so a shell builtin named "log" (for example
# in zsh) cannot shadow it.
log_bin="/usr/bin/log"
if [ ! -x "$log_bin" ]; then
    log_bin="$(command -v log || true)"
fi
if [ -z "$log_bin" ]; then
    printf 'capture-session: unified log tool not found\n' >&2
    exit 1
fi

printf '# capture started %s\n' "$(date '+%Y-%m-%dT%H:%M:%S%z')" >>"$mdns_file"
printf '# capture started %s\n' "$(date '+%Y-%m-%dT%H:%M:%S%z')" >>"$sharingd_file"

"${dns_sd_cmd[@]}" >>"$mdns_file" 2>/dev/null &
mdns_pid=$!

"$log_bin" stream --predicate 'process == "sharingd"' --info --debug >>"$sharingd_file" 2>/dev/null &
log_pid=$!

cleanup() {
    if [ -n "${mdns_pid:-}" ]; then
        kill "$mdns_pid" 2>/dev/null || true
    fi
    if [ -n "${log_pid:-}" ]; then
        kill "$log_pid" 2>/dev/null || true
    fi
    if [ -n "${mdns_pid:-}" ]; then
        wait "$mdns_pid" 2>/dev/null || true
    fi
    if [ -n "${log_pid:-}" ]; then
        wait "$log_pid" 2>/dev/null || true
    fi
}
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM

printf 'Capturing until Ctrl-C...\n'
printf 'mDNS browse log: %s\n' "$mdns_file"
printf 'sharingd log:    %s\n' "$sharingd_file"

# Block until both capture processes exit or a signal arrives.
while kill -0 "$mdns_pid" 2>/dev/null || kill -0 "$log_pid" 2>/dev/null; do
    sleep 1
done

cleanup
printf 'Capture finished.\n'
exit 0
