#!/bin/bash
# Kiki × OpenCode — the desktop mirror of the phone's buddy-run / opencode-warm.
#   opencode-run.sh run "<message>"   run one agent job in ~/Kiki (buddy-run's run_opencode)
#   opencode-run.sh serve             warm OpenCode server on 127.0.0.1:4097 (opencode-warm)
#
# Everything the phone does automatically, done automatically: keys file sourced,
# BUN_OPTIONS cleared, v2 --standalone detection, OPENCODE_CONFIG_CONTENT wiring,
# the AGENTS.md trick for OpenCode 2 < 2.3, free-model auto-pick.
set -u
export PATH="$HOME/.local/bin:$HOME/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
unset BUN_OPTIONS                # the CLI launcher sets a relative BUN_OPTIONS; never inherit a stale one

D="$HOME/.kiki"
W="$HOME/Kiki"
mkdir -p "$W" "$D"

# keys saved by Kiki's Connect window / settings — same as the phone's ~/.buddy/opencode-keys.env
[ -f "$D/opencode-keys.env" ] && . "$D/opencode-keys.env"

OC=""
for c in opencode "$HOME/.local/bin/opencode" "$HOME/.opencode/bin/opencode" \
         "$HOME/.bun/bin/opencode" "/usr/local/bin/opencode"; do
  if command -v "$c" >/dev/null 2>&1; then OC="$(command -v "$c")"; break; fi
  [ -x "$c" ] && OC="$c" && break
done
[ -n "$OC" ] || { echo "kiki-opencode: opencode binary not found" >&2; exit 3; }

# OpenCode 2 (npm @opencode/cli) rather than 1.x (opencode-ai)? 2 needs --standalone,
# or it leaves a background service behind.
v2=0
[[ "$(readlink -f "$OC" 2>/dev/null)" == */@opencode/cli/* ]] && v2=1
standalone=(); [ "$v2" = 1 ] && standalone=(--standalone)

SYS="$D/opencode-system.md"
if [ ! -s "$SYS" ]; then
  cat > "$SYS" <<'EOF'
You are Kiki's coding engine, running inside the user's ~/Kiki workspace on their laptop.
Plan, write code and run commands there. Be concise and practical, verify your work,
and leave the workspace tidy. The user talks to you through Kiki, their desktop assistant.
EOF
fi

build_cfg() {
  python3 - "$SYS" <<'PY'
import json, sys
print(json.dumps({
    "instructions": [open(sys.argv[1], encoding="utf-8").read()],
    "autoupdate": False,
    "share": "disabled",
    "permission": {"bash": "allow", "edit": "allow", "webfetch": "allow"},
}))
PY
}

# OpenCode 2 before 2.3 ignores instructions given through OPENCODE_CONFIG_CONTENT but
# reads its global AGENTS.md (same trick as the phone's buddy-run).
if [ "$v2" = 1 ]; then
  g="$HOME/.config/opencode/AGENTS.md"
  if [ ! -s "$g" ] || head -1 "$g" | grep -q '^<!-- kiki -->'; then
    real="$(readlink -f "$OC")"
    ocv=$(python3 -c "import json,sys;print(json.load(open(sys.argv[1])).get('version',''))" \
      "$(dirname "$(dirname "$real")")/package.json" 2>/dev/null)
    [ -n "$ocv" ] || ocv=$("$OC" --version 2>/dev/null | grep -o '[0-9][0-9.]*' | head -1)
    if [ -n "$ocv" ] && [ "$(printf '%s\n2.3.0\n' "$ocv" | sort -V | head -1)" = 2.3.0 ]; then
      rm -f "$g"
    else
      mkdir -p "${g%/*}" && { echo '<!-- kiki -->'; cat "$SYS"; } > "$g"
    fi
  fi
fi

CFG="$(build_cfg)"
oc() {  # run with the config wired in — but only if it built valid JSON
  if [ -n "$CFG" ] && [ "$CFG" != "null" ]; then
    env OPENCODE_CONFIG_CONTENT="$CFG" "$OC" "$@"
  else
    "$OC" "$@"
  fi
}

# OpenCode builds disagree about where --standalone goes — some reject it with
# "Unrecognized flag". Try each accepted form and fall through on that error.
flag_rejected() {
  [ -s "$1" ] && grep -qi 'unrecognized flag\|unknown flag' "$1"
}

case "${1:-run}" in
  serve)
    cd "$W" || exit 1
    run_serve() {
      local out="$D/oc-serve-attempt.log"
      oc "$@" >"$out" 2>&1
      local code=$?
      cat "$out" >&2
      if [ $code -ne 0 ] && flag_rejected "$out"; then
        return 2
      fi
      return $code
    }
    rc=2
    if [ "${#standalone[@]}" -gt 0 ]; then
      run_serve serve "${standalone[@]}" --port 4097 --hostname 127.0.0.1
      rc=$?
      if [ $rc -eq 2 ]; then
        run_serve "${standalone[@]}" serve --port 4097 --hostname 127.0.0.1
        rc=$?
      fi
    fi
    if [ $rc -eq 2 ]; then
      run_serve serve --port 4097 --hostname 127.0.0.1
      rc=$?
    fi
    exit $rc
    ;;
  run)
    shift
    MSG="${1:?usage: opencode-run.sh run <message>}"
    # model: from the Kiki engine config, else a free model from OpenCode's own
    # catalog (the -free models need no API key at all — just the one-time sign-in)
    MODEL="${KIKI_MODEL:-}"
    if [ -z "$MODEL" ] && [ -f "$D/config.json" ]; then
      MODEL=$(python3 -c "import json,sys;c=json.load(open(sys.argv[1]));e=[x for x in c.get('engines',[]) if '4097' in str(x.get('base_url',''))];print((e[0].get('model') or '') if e else '')" "$D/config.json" 2>/dev/null)
    fi
    if [ -z "$MODEL" ] && [ -f "$HOME/.config/opencode/opencode.json" ]; then
      # the model the user picked in OpenCode itself (kiki login / /models)
      MODEL=$(python3 -c "import json,sys;print(json.load(open(sys.argv[1])).get('model') or '')" \
        "$HOME/.config/opencode/opencode.json" 2>/dev/null)
    fi
    if [ -z "$MODEL" ]; then
      MODEL=$(timeout 20 "$OC" models "${standalone[@]}" 2>/dev/null \
        | grep -E '^[A-Za-z0-9._-]+/\S+$' | grep -i 'free' | head -1)
      [ -n "$MODEL" ] || MODEL=$(timeout 20 "$OC" models 2>/dev/null \
        | grep -E '^[A-Za-z0-9._-]+/\S+$' | grep -i 'free' | head -1)
    fi
    args=(run)
    [ -n "$MODEL" ] && args+=(-m "$MODEL")
    cd "$W" || exit 1
    run_msg() {
      local err="$D/oc-run-attempt.log"
      oc "$@" -- "$MSG" </dev/null 2>"$err"
      local code=$?
      if [ $code -ne 0 ] && flag_rejected "$err"; then
        return 2
      fi
      cat "$err" >&2
      return $code
    }
    rc=2
    if [ "$v2" = 1 ]; then
      run_msg "${args[@]}" --standalone
      rc=$?
    fi
    if [ $rc -eq 2 ]; then
      run_msg "${args[@]}"
      rc=$?
    fi
    exit $rc
    ;;
  models)
    # list available models (provider/model per line) — used by Connect's test
    timeout 20 "$OC" models "${standalone[@]}" 2>/dev/null \
      || timeout 20 "$OC" models 2>/dev/null
    ;;
  *)
    echo "usage: opencode-run.sh run <message> | serve | models" >&2
    exit 2
    ;;
esac
