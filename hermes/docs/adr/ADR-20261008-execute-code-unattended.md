## ADR-20261008 / execute-code-unattended: docker 실행 공간을 쓰는 profile 은 API 경로의 `execute_code` 를 승인 없이 컨테이너에서 돌린다

- **status**: `accepted`
- **개정(2026-12-21)**: Docker 실행 공간의 `approvals.mode` 를 `off` 로 저장해 셸 위험 명령과 승인 경로 쓰기의 Hermes 승인 대기를 없앤다. 아래 개정 절이 승인 모드 결정과 `mode: off` 기각 내용을 대체한다.
- **대체된 부분(2026-11-20)**: 「local 로 되돌릴 때 그 키를 지운다」 경로는 없어졌다. 도구 저장이 local 을 쓰지 않는다. 정책에서 빠진 docker profile 은 셸 계열이 꺼진 뒤에도 이 값이 남지만 `execute_code` 가 꺼져 쓰이지 않는다([ADR-20261120 / no-local-shell](../../../docs/adr/ADR-20261120-no-local-shell.md))
- Date: 2026-10-08
- [ADR-086](../../../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md) 의 실행 공간 설정에 승인 설정 한 칸을 더한다. [ADR-20261008 / connector-output-files](../../../connectors/docs/adr/ADR-20261008-connector-output-files.md) 가 기대는 `execute_code` 를 API 경로에서 쓸 수 있게 한다.

### 결정

**대시보드 plugin 이 profile 의 `terminal:` 을 docker 실행 공간으로 쓸 때 `approvals.unattended_mode: approve` 를 함께 쓴다. local 로 되돌릴 때는 그 키를 지운다.**

| 항목 | 정한 것 |
| --- | --- |
| 쓰는 때 | 셸 계열 도구 저장과 사진 도구 옛 설치가 docker `terminal:` 을 쓰는 같은 설정 쓰기 안에서 |
| 지우는 때 | 같은 두 경로가 `backend: local` 을 쓸 때. 운영자가 직접 넣은 값도 지운다 |
| 그대로 두는 것 | `approvals` 의 다른 키(`mode`, `deny`, `timeout`, `cron_mode` 등)와 셸 계열 도구를 건드리지 않는 저장 |
| 기대는 Hermes 동작 | v0.23.2 는 승인 알림 경로가 없는 실행에서 이 값이 셸 위험 명령과 승인 관문까지 연다. fos-ctx 가 실행 공간 밖의 셸 위험 명령과 승인 경로 쓰기, 모든 `computer_use` 를 먼저 막는다. Hermes 업그레이드 PR3 에서 기준 버전과 계약 테스트를 v0.23.2 하나로 맞췄다 |

Hermes 가 이 판정을 어떻게 하는지는 [실행 공간](../contract/sandbox.md#execute_code-의-승인-판정) 의 "`execute_code` 의 승인 판정" 이 갖는다.

### 맥락

API 경로에서 `execute_code` 를 부르면 Hermes 가 「unattended platform 이라 승인할 사람이 없다」 며 바로 거절했다(2026-10-08).
커넥터가 쓴 목록 파일을 스크립트로 계산하는 흐름이 그 자리에서 끝났다.

Hermes 는 docker 실행 공간의 `execute_code` 를 승인 없이 돌린다. 단 실행 공간에 호스트 경로가 bind mount 돼 있으면 그 예외를 주지 않는다.
ADR-086 의 실행 공간은 `/workspace` 부터 호스트 경로라서 격리한 profile 모두가 이 예외를 받지 못한다.
그다음 Hermes 는 API 서버를 사람이 없는 경로로 분류하고 `approvals.unattended_mode`(기본 `deny`)로 바로 판정한다.
이 판정이 승인 다리(`/v1/runs/{id}/approval`)보다 앞에 있어 승인 카드로도 가지 않는다.

`approvals.*` 는 판정할 때마다 그 실행의 profile 설정을 다시 읽는다. 공유 gateway 에서도 profile 하나에만 적용되고 다시 띄울 필요가 없다.

운영 Hermes 의 판정 함수를 profile 과 같은 조건으로 불러 확인했다.

| 조건 | `execute_code`(호스트 마운트 있음) | 셸 `rm -rf /workspace/tmp` | plugin 승인 요청 |
| --- | --- | --- | --- |
| `deny`, `HERMES_EXEC_ASK` 켜짐 | 거절 | 승인 대기 | 승인 대기 |
| `approve`, `HERMES_EXEC_ASK` 켜짐 | 승인 | 승인 대기 | 승인 대기 |
| `approve`, `HERMES_EXEC_ASK` 꺼짐 | 승인 | **승인** | **승인** |

운영 gateway 는 둘째 줄의 조건이다. 셋째 줄이 계약 시험으로 막아야 하는 상태다.

### 대안 기각

- **운영 명령으로 필요한 profile 에만 넣는다**: 값과 `terminal.backend` 가 따로 움직인다. local 로 돌아간 profile 에 `approve` 가 남으면 `execute_code` 가 Hermes 컨테이너에서 승인 없이 돌아 다른 profile 의 `.env` 에 닿는다.
- **`execute_code` 만 여는 설정을 쓴다**: Hermes 에 도구별 키가 없다.
- **plugin hook 으로 docker 일 때만 허용한다**: `pre_tool_call` hook 은 막거나 승인 요청으로 보낼 수만 있다. 판정은 도구 처리기 안에 있어 hook 이 승인을 줄 수 없다. 판정 함수를 바꿔 끼우는 것은 [ADR-001](../../../docs/adr/ADR-001-hermes를-런타임으로-두고-core를-고치지-않는다.md) 에 어긋난다.
- **스킬이 파일을 쓰고 셸에서 `python3 <파일>` 로 돌리게 한다**: 설정 없이 지금 된다. 열리는 범위는 이 결정과 같은데, Hermes 가 `execute_code` 에 둔 판정을 돌아가는 모양이 된다. 모델이 `execute_code` 를 먼저 부르는 것도 막지 못한다.
- **마운트를 호스트 경로로 보이지 않게 바꾼다**: 판정을 피하는 것이다. 커넥터 출력은 Hermes 와 같은 절대 경로로 붙는 것이 설계라 맞지도 않는다.
- **`approvals.mode: off`**: 셸 위험 명령까지 승인 없이 연다.
- **Hermes 에 API 경로의 `execute_code` 도 승인 카드로 보내 달라고 한다**: core 변경이라 상류의 일이다. 스크립트마다 카드를 눌러야 해 계산 요청마다 사람이 한 번 더 개입한다.

### 결과

- 얻는 것:
  - 격리한 profile 이 API 경로에서 `execute_code` 로 커넥터 출력 파일을 계산한다.
  - 값이 `terminal.backend` 와 같은 쓰기에서 움직여 local profile 에 `approve` 가 남지 않는다.
  - 되돌릴 때 다시 띄우지 않는다. 키를 지우면 다음 호출부터 거절로 돌아간다.
- 감당할 것:
  - **스크립트 안의 `subprocess` 는 셸 위험 명령 판정을 거치지 않는다.** `/workspace` 를 지우는 스크립트가 카드 없이 돈다. 같은 일은 셸의 `python3 <파일>` 로도 지금 승인 없이 된다. 닿는 범위는 그 사용자의 `/workspace`, 읽기 전용으로 붙인 경로, 인터넷과 실행 공간 망으로 셸과 같다.
  - 스크립트가 RPC 로 부르는 도구는 Hermes 로 돌아와 원래 판정을 다시 받는다.
  - 스크립트가 읽은 글을 인터넷으로 보내는 길은 [커넥터 READ 데이터의 흐름](../../../docs/features/connectors/connector-policy/flow.md) 의 RF-08 과 같은 통제 없음이다. 스크립트 안에서 커넥터 도구를 부르는 길(RF-08a)은 그대로 거절된다.
  - **Hermes 가 API 경로에서 ask 문맥을 끄면 이 값이 셸 위험 명령과 커넥터 승인까지 연다.** v0.23.2 가 그렇게 바뀌었다. 아래 「v0.23.2 에서 바뀐 기대」 를 본다.
  - 이미 docker 인 profile 은 셸 계열 도구를 다시 저장해야 값이 들어간다. 반영은 운영이 한다.

### v0.23.2 에서 바뀐 기대 (2026-11-17)

v0.23.2 는 `/v1/runs` 실행에 승인 알림 경로가 등록돼 있지 않으면 ask 문맥을 끈다. 그러면 셸 판정(`check_all_command_guards`)과 승인 관문(`_run_approval_gate`)이 `unattended_mode` 로 바로 정한다.
그러면 이 결정이 쓰는 `approve` 가 셸 위험 명령, 승인이 필요한 경로의 파일 쓰기, `computer_use` 까지 사람 없이 연다.
결정은 그대로 두고(`execute_code` 는 계속 연다), fos-ctx 의 `pre_tool_call` 이 그 셋을 먼저 막는다(`docs/features/platform/hermes-upgrade/spec.md` 의 REQ5, DECISION8).

| 조건 | `execute_code` | 셸 위험 명령 | 승인 경로 쓰기 | `computer_use` |
| --- | --- | --- | --- | --- |
| v0.23.2, `approve`, 알림 경로 없음 | 승인 | fos-ctx 가 바로 거절 | fos-ctx 가 바로 거절 | fos-ctx 가 바로 거절 |

v0.21.6 전환 당시에는 승인 파일 판정을 생략해 승인 시간 초과로 거절했다. Hermes 업그레이드 PR3 은 이 예외를 제거했다. 현재 판정 함수를 읽지 못하거나 판정하지 못하면 fos-ctx 가 즉시 막는다.

기각한 대안:

- **`unattended_mode: deny` 로 바꾼다**: docker 실행 공간의 `execute_code` 까지 닫혀 이 결정의 목적이 사라진다.
- **위험 명령 패턴을 fos-ctx 에 복제한다**: Hermes 를 올릴 때마다 어긋난다. Hermes 의 판정 함수를 부르고 위치와 시그니처를 계약 시험이 지킨다.

- **적용 범위**: 대시보드 plugin 의 셸 계열 도구 저장과 사진 도구 옛 설치, fos-ctx 의 승인 관문 막기, Hermes 계약 시험. 설정 모양은 [`hermes/README.md`](../../README.md) 의 「셸 실행 공간」 이 갖는다.

### 실행 공간의 승인 판정 개정 (2026-12-20)

사용자 결정으로 실행 공간 안에서 셸 위험 명령과 승인 경로 쓰기를 허용한다. 실행별 정책에서 Docker 실행 공간인지 확인하고, 실행 공간 밖의 위험 동작과 비밀값 경로, `computer_use` 를 막는다. 현재 동작은 [실행 공간 계약](../contract/sandbox.md#execute_code-의-승인-판정)이 갖는다.

### Docker profile 의 승인 대기 제거 (2026-12-21)

Runs API 가 승인 알림 경로를 등록하면 `unattended_mode: approve` 로 저장해도 호스트 마운트가 있는 Docker 실행 공간의 위험 명령은 사람을 기다린다. 기존 사용자 결정대로 동작하도록 `approvals.mode: off` 를 같은 저장에 더한다.
`mode`, `unattended_mode` 를 덮고 `deny`, `timeout` 등 나머지 승인 설정은 유지한다. 강제 차단과 fos-ctx 의 검사, Control Plane 의 도구 판정은 계속 적용된다.
정책에서 빠져 셸 계열 도구가 꺼진 profile 에는 두 승인 설정이 남는다. 다음 Docker 실행 공간 저장에서 다시 쓴다. 도구 저장에서 local 실행 공간을 켜는 경로는 없다.
모드가 영향을 주는 다른 Hermes 동작과 확인 방법은 [실행 공간 계약](../contract/sandbox.md#execute_code-의-승인-판정)이 갖는다.
