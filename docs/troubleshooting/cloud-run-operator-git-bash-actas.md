# 운영자 PC에서 Cloud Run Job 생성 명령이 막히는 경우(Windows Git Bash, 실행 계정 actAs)

## 증상과 기대 결과

2026-11-30 human 운영자가 Windows PC의 Git Bash에서 [카탈로그 갱신 job 운영 절차](../../deploy/cloudrun/README.md#운영-절차운영자-human-승인-뒤)를 실행했다. 기대 결과는 문서의 명령을 순서대로 실행해 전용 실행 계정으로 job을 만드는 것이었다. 실제로는 아래 단계에서 막히거나 우회가 필요했고, 일부는 오류 문구가 실제 원인과 다른 곳을 가리켰다.

출처 구분: "관찰"은 운영자가 붙여 준 명령 출력으로 리드가 확인한 것이고, "운영자 보고"는 출력 없이 결과만 보고받은 것이다.

| 단계 | 보인 증상(관찰) | 실제 원인 | 오해하기 쉬운 방향 |
|---|---|---|---|
| `gcloud ... \| jq` | `jq: command not found`와 함께 gcloud가 `OSError: [Errno 22]`로 비정상 종료 | Git Bash에 `jq`가 없었다 | gcloud 설치·version 문제 |
| `jq` 설치 뒤 새 Git Bash 창 | `The project property is set to the empty string` | 새 창에는 이전 창에서 지정한 `PROJECT` 등이 없어 `--project ""`가 됐다 | gcloud 기본 project 설정 문제 |
| `jq` 출력을 파일·변수에 저장 | (예방 조치) | Windows용 `jq`는 줄 끝에 CR(carriage return, `\r`)을 낼 수 있다 | - |
| 한글 메시지 출력 | Git Bash 화면에서 한글이 깨져 보임 | 터미널 표시 문제이며 로그·파일 내용의 문제가 아니다 | 로그 인코딩 손상 |
| render 결과 경로 | `/catalog-refresh-job.yaml` 경로 오류 | `out="$(mktemp -d)"`로 정한 `$out`이 다음 단계에서 비어 있었다. 왜 비었는지는 확인하지 않았다 | template·render 함수 문제 |
| 전용 계정으로 `gcloud run jobs replace` | `Permission 'iam.serviceaccounts.actAs' denied on service account decision-assistant-catalog@decision-assistant-prod.iam.gserviceaccount.com` | 명령을 실행한 운영자 개인 계정에 실행 계정에 대한 `actAs`가 없었다 | 배포용 계정이나 job 자체의 권한 문제 |

## 원인과 확인 범위

확인된 사실:

- `jq` 미설치: `winget install jqlang.jq`로 설치하고 Git Bash를 새 창으로 연 뒤 같은 파이프가 동작했다(관찰). gcloud의 `OSError`는 파이프의 받는 쪽이 없어서 생긴 2차 증상으로 본다(추론, gcloud 내부 동작은 확인하지 않았다).
- 빈 project: 변수를 다시 지정하자 해소됐다(관찰).
- `actAs` 거부: 운영자 개인 계정에는 전용 실행 계정에 대한 `actAs`가 없었다(관찰). project Owner에는 `actAs`가 포함되므로 이 계정은 Owner가 아니라고 본다(거부 사실에서의 추론, 역할은 조회하지 않음). human 승인으로 그 계정에 전용 실행 계정 하나에 대한 `roles/iam.serviceAccountUser`를 임시로 준 뒤 같은 `replace`가 성공했다. 이후 권한을 회수했다(회수와 그 확인은 운영자 보고). job 정의를 만들거나 바꾸는 사람에게 실행 계정의 `actAs`가 필요하다는 것을 job 생성 시점에 대해 관찰로 확인했다.
- 기존 purge·backup job은 runtime 계정으로 실행하며 2026-11-28 리드가 만들었다. 그때는 같은 거부가 기록되지 않았다. 명령 실행자가 runtime 계정의 `actAs`를 이미 갖고 있었기 때문으로 본다(추론, 그 권한의 출처는 확인하지 않았다). 실행 계정을 새로 만들면 이 차이가 처음 드러난다.

확인하지 않은 것:

- render 경로가 빈 원인. 같은 창의 다음 명령에서 `$out`이 비었는지, 새 창에서 이어 실행했는지 기록이 없다. 고정 경로 `~/decision-assistant/render`(저장소 밖)로 바꿔 진행했다.
- 배포용 계정의 `gcloud run jobs update --image`에도 실행 계정의 `actAs`가 필요한지. 배포용 계정에는 미리 전용 계정의 `roles/iam.serviceAccountUser`를 줬으므로 다음 배포의 릴리스 노트로 통과 여부만 확인할 수 있다.
- 운영자 계정의 `actAs`가 수동 실행(`jobs execute`), Scheduler job 생성, 배포 image 갱신에는 필요 없다는 판단. 각 작업이 요구하는 권한(job 수준 실행 권한, Scheduler 호출 계정의 `actAs`, 배포용 계정의 `actAs`)에 근거한 리드 판단이다.

## 조치

상태: **해결**(render 경로는 원인 미확인, 우회). [Cloud Run 배포 문서](../../deploy/cloudrun/README.md)에 다음을 반영했다.

- [최초 생성과 설정 변경](../../deploy/cloudrun/README.md#최초-생성과-설정-변경운영자): Windows Git Bash 준비 사항(`jq` 설치와 새 창, 변수 재지정, `tr -d '\r'`, 영문 출력 문구 권장), 비공개 env 파일이 없을 때 운영 서비스 설정에서 만드는 명령.
- [카탈로그 갱신 job 3단계](../../deploy/cloudrun/README.md#운영-절차운영자-human-승인-뒤): 저장소 밖 고정 render 경로, `replace` 전후의 운영자 `actAs` 임시 부여·회수 명령. 운영자 email은 `gcloud config get-value account`로 읽고 저장소에 적지 않는다.

## 다음 진단에서 반복할 판단

- 파이프 앞의 gcloud가 Python 예외로 끝나면 파이프 뒤 명령이 있는지 먼저 본다.
- `project property is set to the empty string`처럼 빈 값 오류가 나면 gcloud 설정보다 shell 변수가 지정된 창인지 먼저 확인한다.
- 실행 계정을 새로 만드는 작업은 계정 권한뿐 아니라 명령을 실행하는 사람의 `actAs`도 함께 계획한다. 운영자 개인 계정에는 그 계정 하나에 대해서만, 필요한 명령 앞뒤로 부여·회수한다. 회수 명령은 원래 있던 같은 binding도 지우므로, 이미 권한이 있는 계정에는 부여·회수를 하지 않는다.
