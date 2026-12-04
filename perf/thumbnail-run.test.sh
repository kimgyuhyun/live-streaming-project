#!/usr/bin/env bash
set -euo pipefail
shopt -s inherit_errexit

echo 'should create a fresh smoke run without touching committed evidence when the checkout already contains a completed measurement'
repo=$(pwd -P)
fixture=$(mktemp -d -t thumbnail-run.XXXXXXXX)
fixture=$(cd "$fixture" && pwd -P)
fixture_parent=$(cd "$(dirname "$fixture")" && pwd -P)
cleanup() {
  [[ "$fixture" == "$fixture_parent"/thumbnail-run.* ]] && rm -rf -- "$fixture"
}
trap cleanup EXIT

mkdir -p "$fixture/perf/issue-116/smoke" "$fixture/bin"
cp perf/thumbnail-run.sh "$fixture/perf/thumbnail-run.sh"
git -C "$repo" show HEAD:perf/issue-116/plan-start.txt > "$fixture/perf/issue-116/plan-start.txt"
git -C "$repo" show HEAD:perf/issue-116/smoke/meta.txt > "$fixture/perf/issue-116/smoke/meta.txt"
before=$(sha256sum "$fixture/perf/issue-116/plan-start.txt" "$fixture/perf/issue-116/smoke/meta.txt")

cat > "$fixture/bin/node" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$@" > "$THUMBNAIL_FIXTURE/preflight-args.txt"
exit 77
STUB
cat > "$fixture/bin/docker" <<'STUB'
#!/usr/bin/env bash
touch "$THUMBNAIL_FIXTURE/unexpected-docker-call"
exit 98
STUB
chmod +x "$fixture/bin/node" "$fixture/bin/docker"

if (cd "$fixture" && PATH="$fixture/bin:$PATH" THUMBNAIL_FIXTURE="$fixture" bash perf/thumbnail-run.sh smoke); then
  echo 'Expected the preflight stub to stop the runner before Docker' >&2
  exit 1
else
  code=$?
fi
[[ "$code" == 77 ]] || { echo "Expected fresh run to reach the preflight stub (77), got $code" >&2; exit 1; }
after=$(sha256sum "$fixture/perf/issue-116/plan-start.txt" "$fixture/perf/issue-116/smoke/meta.txt")
[[ "$before" == "$after" && ! -e "$fixture/unexpected-docker-call" ]]
fresh_report=$(awk '$0=="--out" { getline; print; exit }' "$fixture/preflight-args.txt")
[[ "$fresh_report" != perf/issue-116/host-before-smoke.txt ]]
fresh_root=$(dirname "$fresh_report")
[[ -d "$fixture/$fresh_root/smoke" && -s "$fixture/$fresh_root/plan-start.txt" ]]
[[ "$(<"$fixture/$fresh_root/plan-start.txt")" != "$(<"$fixture/perf/issue-116/plan-start.txt")" ]]
