-- Oracle가 무엇에 CPU·시간을 쓰는지 누적값 한 벌(#97 진단). perf/donation-diag.sh가 측정 구간 앞뒤로 찍어 차이를 낸다
set markup csv on quote off
prompt ### sql
select sql_id, executions, cpu_time, elapsed_time, buffer_gets, rows_processed,
       replace(replace(replace(substr(sql_text, 1, 90), ',', ' '), chr(10), ' '), chr(9), ' ') sql_text
  from v$sqlarea where cpu_time > 0;
prompt ### event
select wait_class, replace(event, ',', ' ') event, total_waits, time_waited_micro
  from v$system_event where wait_class <> 'Idle';
prompt ### time
select stat_name, value from v$sys_time_model;
prompt ### stat
select name, value from v$sysstat
 where name in ('user commits', 'redo size', 'execute count', 'parse count (total)', 'parse count (hard)',
                'session logical reads', 'physical reads', 'redo synch writes', 'redo synch time (usec)');
