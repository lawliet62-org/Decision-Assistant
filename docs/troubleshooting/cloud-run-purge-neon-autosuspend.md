# 휴지통 만료 삭제 job의 첫 task 시도가 기동 중 DB 연결 종료로 실패하는 경우

## 증상과 기대 결과

2026-11-29 Cloud Scheduler의 첫 예약 실행에서 `decision-assistant-purge` job([배포 문서](../../deploy/cloudrun/README.md#cloud-run-job휴지통-만료-삭제백업))의 execution `v8v2x`는 성공으로 끝났지만, 두 번째 task 시도에서야 성공했다. 첫 시도(attempt 0)는 Spring Boot 기동 중에 실패했다.

- Hikari: `This connection has been closed.`
- Hibernate가 기동 중 DB metadata를 읽는 단계에서 `JDBCConnectionException: Unable to obtain isolated JDBC connection`
- 이어서 `Container called exit(1)`

기대 결과는 첫 시도에서 기동해 `product_event=decision_purge_run outcome=success`를 남기고 끝나는 것이다. 전날 직접 실행(`gcloud run jobs execute --wait`)에서는 그렇게 끝났다.

execution이 성공으로 끝나므로 execution 목록만 보면 실패가 보이지 않는다.

## 관찰한 시간 순서(2026-11-29, UTC)

| 시각 | 사건 |
|---|---|
| 03:00:09 | backup execution `qvtr7` 시작 |
| 03:00:29 | Neon `start_compute`(backup이 compute를 깨움) |
| 03:00:32 | backup 종료(`backups/neon/20261129T030029Z.dump`, 92,039 byte) |
| 03:05:09 | purge execution `v8v2x` 시작 |
| 03:05:24 | purge attempt 0 시작 |
| 03:05:45 | Neon `suspend_compute` |
| 03:05:45 | purge attempt 0 기동 실패, `Container called exit(1)` |
| 03:05:59 | purge attempt 1 시작 |
| 03:06:18 | Neon `start_compute` |
| 03:06:36 | `outcome=success purged=0 remaining=0` |

Neon 시각은 Neon의 operation 기록, 나머지는 Cloud Run execution과 log에서 리드가 확인했다.

## 원인 추정과 확인 범위

확인된 사실:

- 첫 시도의 실패 시각과 Neon `suspend_compute` 시각이 초 단위까지 같다(03:05:45).
- `suspend_compute`는 backup이 끝난 03:00:32에서 약 5분 뒤다. Neon compute는 5분 유휴 뒤 0으로 줄어든다([ADR 0025](../decisions/0025-cloud-run-neon-deployment.md#결과와-제약)).
- 두 번째 시도는 Neon이 일시중지된 뒤 시작했고, 시도 중에 `start_compute`가 일어난 뒤 성공했다. 즉 일시중지된 Neon을 깨우는 cold start에서는 purge가 정상 동작했다. backup도 03:00에 일시중지된 Neon을 깨워 성공했다.
- 2026-11-28 직접 실행과 강제 실행의 purge execution은 모두 성공했다(task 시도 수는 기록하지 않았다).

추론: purge가 Neon의 자동 일시중지 직전에 연결했고, 일시중지가 그 연결을 닫아 기동이 실패했다. purge 예약 시각(03:05)이 backup(03:00)이 깨운 compute가 5분 유휴 뒤 일시중지되는 시각과 겹친 것이 조건이다.

불확실성:

- purge가 연결을 연 정확한 시각은 기록하지 않았다.
- 연결이 열려 있는데도 Neon이 일시중지한 이유, 즉 Neon이 무엇을 활동으로 보고 유휴 시간을 세는지는 확인하지 않았다.
- 같은 겹침이 매번 실패를 일으키는지는 한 번의 관찰로만 안다.

## 조치

상태: **완화 적용, 변경 뒤 4일(2026-11-30 - 2026-12-03) 재발 없음.** 효과는 추론이다.

- 2026-11-29 리드가 human 승인 아래 purge Scheduler job의 schedule을 `5 3 * * *`에서 `15 3 * * *`(UTC)로 바꿨다. backup이 깨운 compute의 일시중지(03:05 무렵)와 겹치지 않게 하고, purge가 backup처럼 일시중지된 Neon을 깨워 시작하게 한다. 명령과 현재 값은 [Cloud Scheduler 절](../../deploy/cloudrun/README.md#cloud-scheduler운영자-human-승인-뒤)에 있다.
- job 정의의 `maxRetries: 1`은 그대로 둔다. 이번 실패를 흡수한 것이 이 재시도다.
- 변경 뒤 2026-11-30 - 2026-12-03 예약 실행에서 purge는 매일 첫 task 시도에 성공했다(failed 0, retried 0. execution `smlj7`, `bxrbl`, `b52gw`, `xjr44`). Neon compute는 backup 뒤 03:05:30 무렵 일시중지됐고, purge 때 03:15:3x에 다시 시작해 purge 중에는 일시중지되지 않았다(관찰, 리드 확인). 이 시각 변경이 실패 조건을 피했다고 본다(추론, 4일 관찰). 세부는 [배포 문서의 확인한 항목](../../deploy/cloudrun/README.md#확인한-항목과-미검증-항목)에 있다.

남은 위험(추론): 03:15 무렵 다른 접속(사용자 요청, backup 지연)이 Neon을 깨워 두면 그 접속이 끝난 뒤 5분 시점과 purge 기동이 다시 겹칠 수 있다. 이 경우에도 재시도 한 번이 남는다.

## 다음 진단에서 반복할 판단

- execution 성공만 보지 않는다. task 시도가 두 번이고 첫 시도(attempt 0)에 `Container called exit(1)`이 있으며 다음 시도가 성공했다면 이 사례를 먼저 의심한다.
- 첫 시도의 실패 시각을 Neon operation 기록의 `suspend_compute` 시각과 비교한다. 같으면 일시중지와의 겹침, 다르면 다른 원인(자격 증명, 네트워크, 기동 설정)을 본다.
- log는 문자열 조건으로 찾는다. 아래 필터 조합 자체는 이번에 실행해 보지 않았다.

  ```bash
  gcloud logging read 'resource.type="cloud_run_job" AND resource.labels.job_name="decision-assistant-purge" AND ("Container called exit" OR "JDBCConnectionException" OR "decision_purge_run")' \
    --project decision-assistant-prod --freshness 2d --limit 20 --format json \
    | jq -r '.[] | "\(.timestamp) \(.textPayload // .jsonPayload.message // "")"'
  ```

- 재시도까지 실패하면 execution이 실패로 끝나고 그날의 만료 삭제는 다음 예약 실행으로 미뤄진다고 본다(추론, 아직 관찰하지 않았다). 즉시 수동 실행할지는 운영자가 판단한다.
- schedule을 다시 바꿀 때는 backup 시각과 Neon의 5분 유휴 일시중지를 함께 본다.
