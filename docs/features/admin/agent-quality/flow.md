# 에이전트 품질 흐름

관리자가 평가 전용 사용자를 준비한 때부터, 배포 뒤 확인이나 묶음 평가가 그 사용자로 문항마다 새 대화를 돌려 판정하고, 결과와 남긴 대화를 관리자 품질 화면에 보일 때까지의 흐름이다.

대조: 2026-12-08 (main 9dab03e8e)

기능의 핵심과 처음 볼 곳은 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  prepare[관리자가 평가 전용 사용자를 준비한다. 다시 불러도 빠진 것만 채운다]:::web
  user[허용 목록 행, Hermes profile, 구글 로그인을 하지 않는 사용자, 비공개 에이전트가 생긴다]:::cp
  policy[운영이 그 profile 을 실행 공간과 첨부 정책에 등록한다]:::hermes
  pick{관리자가 확인의 모델을 정했고 지금 쓸 수 있나}:::cp
  blocked[기능을 보내지 않고 토큰 없음 같은 까닭으로 실패를 남긴다]:::cp
  deploy[배포 뒤 확인이 공용 단계나 고정한 모델로 기능별 실행기와 규칙 판정을 돌린다]:::cp
  bundle[관리자가 지금 돌리기나 run-eval 스크립트로 묶음 평가를 시작한다]:::web
  slot{설치 전체에서 하나만 도는 실행 슬롯을 쥘 수 있나}:::cp
  busy[409 QUALITY_RUN_BUSY 로 거절하고 끝난 뒤 다시 시작하라고 안내한다]:::web
  items[문항마다 평가 사용자의 새 대화를 열어 돌린다]:::cp
  run[단계나 고정한 모델로 대화 실행이 돈다]:::hermes
  grade[묶음 파일이 정한 규칙으로 문항을 판정한다]:::cp
  clean[문항이 만든 것을 비우고 슬롯을 놓는다]:::cp
  screen[품질 화면이 묶음별, 문항별 결과와 30일 동안 남긴 대화를 보인다]:::web

  prepare --> user
  user -.-> policy
  user --> pick
  pick -- 정하지 않음 --> deploy
  pick -- 정했고 쓸 수 있음 --> deploy
  pick -- 정했지만 쓸 수 없음 --> blocked --> screen
  deploy --> screen
  user --> bundle --> slot
  slot -- 못 쥠 --> busy
  slot -- 쥠 --> items --> run --> grade --> clean --> screen

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 평가 전용 사용자 준비 | 관리자 화면, Control Plane, Hermes | [평가 전용 사용자](#평가-전용-사용자) |
| 배포 뒤 확인의 모델 | 관리자 API, Control Plane, Hermes | [배포 뒤 확인의 모델](#배포-뒤-확인의-모델) |
| 묶음 평가 시작과 슬롯 | 관리자 화면, Control Plane | [묶음 평가](#묶음-평가) |
| 모델을 고정한 평가 | Control Plane, Hermes | [모델을 고정한 평가](#모델을-고정한-평가) |
| 묶음마다 세는 규칙 | Control Plane | [답변 품질](../../chat/answer-quality/README.md), [서비스 개념 흐름의 평가 세트](../../agent/service-concepts/flow.md#평가-세트) |
| 시나리오 | Control Plane | [시나리오 검증 흐름](../scenario-checks/flow.md) |

## 멈춤과 실패

- 다른 그룹의 평가가 돌거나 지난 평가가 비우기를 마치지 못했으면 묶음 평가는 시작하지 않는다. 지난 평가가 정리 기한을 넘기면 남은 것을 격리하고 다음 평가가 시작한다.
- 배포 뒤 확인은 평가가 돌아도 바로 시작한다.
- 운영이 평가 profile 을 정책에 등록하기 전이면 준비 상태의 빠진 것에 남고 도구가 켜지지 않는다.
- 배포 뒤 확인에 정한 모델의 토큰이 없거나 거절됐거나 한도가 차면 공용 모델로 넘어가지 않고 그 까닭으로 실패한다.
- 모델을 고정한 평가에서 다른 모델로 돈 실행이 있는 문항은 판정에서 빠진다.

## 평가 전용 사용자

배포 뒤 확인은 실제 사용자의 데이터를 건드리지 않도록 평가 전용 사용자로 돈다. 관리자가 `POST /api/v1/admin/quality/evaluation-user`(본문 `hermesProfile`)로 한 번 준비하고 `GET` 으로 상태를 읽는다. 다시 불러도 빠진 것만 채운다.

- 준비하면 허용 목록 행과 Hermes profile, 사용자(`MEMBER`, `app_user.evaluation` 참), 비공개 기본 비서와 위임 대상 에이전트, 늘 넣는 기억 한 줄이 생긴다
- 이 사용자는 구글 로그인을 하지 않는다. 구글 로그인 판정만 막고, 운영 쪽이 만든 일반 토큰과 웹 세션으로는 사람처럼 들어온다([평가 사용자를 실제 사용자처럼 쓰기](../evaluation-user-access/spec.md)). 관리자 사용자 목록에는 "평가용" 으로 보이고, 에이전트가 비공개라 다른 사용자의 고르기와 멘션에 나오지 않는다
- 기본 비서의 도구(첫 로그인 기본 도구와 그림, 사진 도구)는 실행 공간 안에서만 켠다. 운영이 그 profile 을 실행 공간과 첨부 정책에 먼저 등록해야 한다. 등록 전이면 상태의 빠진 것에 `POLICY_REGISTRATION_REQUIRED` 가 남는다(설계 "운영 저장소에 넘길 요청"). 처음 준비한 직후에는 도구 켜기가 요청 밖에서 돌아 잠시 남을 수 있으니 `GET` 으로 다시 읽는다. Hermes 가 도구 목록을 돌려주지 않으면 `TOOLS_UNREADABLE` 이다
- 카탈로그에 쓰기 도구 플러그인(커리어)이 있으면 상태는 그 바인딩이 기본 비서에 `READY` 로 붙었는지도 본다. 붙지 않았으면 `WRITE_TOOL_UNBOUND`(다시 준비한다), gateway 반영을 기다리면 `WRITE_TOOL_APPLYING`(몇 분 뒤 다시 읽는다), 재시작을 기다리면 `WRITE_TOOL_RESTART_REQUIRED`(재시작 감지를 기다리고, 오래 남으면 연결 반영 확인에서 다시 확인한다), 자동 반영이 실패했으면 `WRITE_TOOL_APPLY_FAILED`(기다려도 다시 시도하지 않으니 연결 반영 확인에서 다시 확인한다), 카탈로그를 읽지 못하면 `WRITE_TOOL_UNREADABLE` 이다. 카탈로그에 그 플러그인이 없는 환경은 보지 않는다
- 빠진 것의 `PRIMARY_AGENT` 는 다시 준비해도 채우지 않는다. 기본 비서는 지울 수 없어 첫 로그인이 허용 목록 행을 찾지 못했을 때만 생기므로, 사람이 허용 목록 행과 평가 사용자를 확인해 조치한다

숨기는 곳 전체와 만드는 순서는 설계의 "평가 전용 사용자" 가 갖는다.

## 묶음 평가

평가 묶음은 `backend/quality/src/main/resources/quality/bundles/` 의 파일 하나씩이고, 평가 실행기가 평가 전용 사용자로 문항마다 새 대화를 열어 돌린다. 관리자 "품질" 화면 "실행 기록" 탭의 "지금 돌리기" 나 `scripts/dev/run-eval.ts --bundle <id>`(관리자 토큰)로 시작한다. 결과는 묶음별, 문항별로 남고, 실패 문항과 사람 비교 문항의 대화는 30일 동안 "대화 보기" 로 읽는다. 묶음 파일 형식과 흐름, 비우기는 설계의 "PR2a: 평가 사용자로 묶음 문항 돌리기" 가 갖는다.

묶음은 아침 브리핑이나 예약 작업의 실제 발화를 일으키지 않는다. 차례의 `scheduled` 는 예약 작업과 같은 지시로 도는 turn 하나를 열 뿐이다. 실제 발화 줄을 타는 브리핑과 예약 작업, 스킬 맡기기, 그 결과를 전하는 답은 같은 품질 화면의 시나리오가 [작업 단계](../scenario-checks/flow.md#작업-단계)로 본다. 두 실행기는 평가 전용 사용자와 실행 슬롯, 비우기를 함께 쓴다.

묶음 평가는 설치 전체에서 하나만 돈다. 다른 그룹의 평가가 돌거나 지난 평가가 비우기를 마치지 못했으면 "지금 돌리기" 는 409 `QUALITY_RUN_BUSY` 로 거절되고, 화면은 끝난 뒤 다시 시작하라고 안내한다. 지난 평가가 정리 기한(기본 30분)을 넘기면 남은 것을 격리하고 다음 평가가 시작한다. 배포 뒤 확인은 평가가 돌아도 바로 시작한다. 규칙은 [ADR-20261203 / quality-run-slot](../../../../backend/docs/adr/ADR-20261203-quality-run-slot.md)이 갖는다.

묶음마다 세는 규칙은 그 기능 파일이 갖는다. 답변 품질과 어려운 답변 묶음은 [`answer-quality.md`](../../chat/answer-quality/README.md) 의 "답변 품질 평가", 서비스 개념 묶음은 [`service-concepts.md`](../../agent/service-concepts/flow.md) 의 "평가 세트" 다.

## 배포 뒤 확인의 모델

관리자가 `PUT /api/v1/admin/quality/check-model` 로 개인 구독 범주와 단계를 정하면 다음 확인부터 문항, 위임, 자동 turn, 예약 발화가 모두 그 모델로 돈다. `DELETE` 로 비우면 공용 단계로 돌아간다. 평가 사용자에게 그 구독의 토큰이 있어야 한다. 정한 모델과 기능마다 실제로 돈 모델이 결과에 남고, 다른 모델로 돈 실행이 있으면 `MODEL_MISMATCH` 로 실패한다. 그림은 ChatGPT 구독이 만들므로, 다른 구독의 모델을 정했으면 그림 문항은 보내지 않고 `SKIPPED` 로 적는다. 토큰 없음, 거절, 한도, 그림 서비스 한도를 나누는 까닭 코드는 [설계](design.md#배포-뒤-확인의-모델) 가 갖는다.

## 모델을 고정한 평가

`run-eval.ts --provider <provider> --model <모델 id>` 는 단계 대신 모델을 고정해 묶음을 돌린다. 문항 대화와 답의 의미 채점이 그 모델로 돌고, 문항마다 실제로 돈 provider 와 모델, 도구 호출 수, 토큰, 금액, 실패 실행의 오류 코드를 결과에 남긴다. 다른 모델로 돈 실행이 있으면 그 문항은 `MODEL_MISMATCH` 로 판정에서 빠진다. OpenRouter 모델은 id 가 `:free` 로 끝나야 하고, 유료 경로는 `--allow-paid` 를 준 때만 돈다. 구조는 설계의 "모델을 고정한 평가" 가 갖는다.

## 현재 백엔드의 빌드 커밋

관리자는 `GET /api/v1/admin/build-revision` 로 이번 요청에 답한 백엔드에 빌드 시 들어간 `sourceCommit` 한 값만 읽을 수 있다. 관리자가 아닌 사용자의 세션이나 프로필 토큰은 받지 않는다. 40자리 소문자 16진수가 아니거나 기록을 읽지 못하면 모르는 값(`null`)을 돌리고, 실행 환경 값으로 대신하지 않는다. 응답은 캐시에 저장하지 않는다. 헬스 체크와 평가 시작, 실행 기록은 바꾸지 않는다. 이 값은 다른 인스턴스나 Web 의 커밋, 이미지 digest, 과거 평가 실행의 커밋 또는 운영 전체 배포 성공을 보장하지 않는다.
