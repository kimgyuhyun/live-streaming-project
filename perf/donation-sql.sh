#!/usr/bin/env bash
# 측정 전용 프로젝트(live-streaming-perf)의 Oracle에서 SQL을 돌린다(#81). 비밀번호는 명령 인자가 아니라 표준 입력으로 넘긴다.
# 사용: perf/donation-sql.sh app|system < 파일.sql     app = 앱 사용자(DB_USERNAME), system = V$ 조회용
# 저장소 루트에서, 루트 .env를 읽는다
set -euo pipefail
# Git Bash(Windows)가 /nolog를 윈도 경로로 바꾸지 않게
export MSYS_NO_PATHCONV=1
set -a; . ./.env; set +a
P="docker compose -p ${PERF_PROJECT:-live-streaming-perf} -f compose.yml -f perf/compose.perf.yml -f perf/compose.donation.yml"
case "$1" in
  app) USER_PASS="${DB_USERNAME}/\"${DB_PASSWORD}\"" ;;
  system) USER_PASS="system/\"${ORACLE_PASSWORD}\"" ;;
  *) echo "app 또는 system" >&2; exit 2 ;;
esac
{ printf 'whenever sqlerror exit failure\nconnect %s@FREEPDB1\nset heading on feedback off pagesize 100 linesize 200 trimspool on\n' "$USER_PASS"; cat; printf '\nexit\n'; } \
  | $P exec -T oracle sqlplus -s /nolog
