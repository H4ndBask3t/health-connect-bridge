#!/usr/bin/env sh
# CI/self-check: every file in spec/examples/valid must pass and every file in spec/examples/invalid must fail,
# with both validators. Exit 0 = the validators and the samples agree.
set -u
cd "$(dirname "$0")/.."
fail=0
for v in "python3 tools/validate.py" "node tools/validate.mjs"; do
  for f in spec/examples/valid/*.json; do $v "$f" >/dev/null || { echo "expected VALID: $f ($v)"; fail=1; }; done
  for f in spec/examples/invalid/*.json; do $v "$f" >/dev/null && { echo "expected INVALID: $f ($v)"; fail=1; }; done
done
[ $fail -eq 0 ] && echo "examples OK (python + node)"
exit $fail
