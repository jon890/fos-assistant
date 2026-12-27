# 비서 지시문의 흐름

관리자가 비서의 지시문을 화면에서 고쳐 저장한 때부터, 다음 실행이 그 글로 돌고 이전 버전으로 되돌릴 때까지의 흐름이다.
"지금 흐름" 은 공통 지침만 고칠 수 있는 지금의 코드다. "바꿀 흐름" 은 지시문의 원본을 DB 하나로 옮긴 뒤이고, 토대와 공통 지침의 열네 절([README](README.md) 의 목록), 아침 브리핑, 지켜보기, 맡길 일 제안, 지식과 프로필 처음 채우기만 구현했다.

대조: 2026-12-26 (main 1af562c3d)

기능의 핵심과 처음 볼 곳은 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

## 지금 흐름

지시문의 원본이 둘이다. 공통 지침은 코드의 기본값과 그룹이 고친 글로 나뉘고, 나머지 지시문은 코드에 있다. 위에 적은 구현한 지시문은 이미 DB 에서 읽어 이 그림에 넣지 않는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  code[코드의 지시문 상수와 파일. 도구 설명, 판단 지시, 공통 지침의 기본값]:::cp
  deploy[개발자가 PR 로 고치고 배포한다]:::human
  edit[관리자가 아직 옮기지 않은 공통 지침 절 하나를 고쳐 저장한다]:::web
  check{읽은 버전이 지금과 같은가}:::rule
  conflict[저장을 거절하고 쓰던 글과의 차이를 보인다]:::web
  store[그룹의 줄에 고친 글과 최근 20 버전을 남긴다]:::cp
  changed{배포로 기본값이 바뀌었나}:::rule
  choose[관리자가 새 기본값과 고친 글 가운데 고른다]:::human
  run{읽을 수 있는 고친 글이 있나}:::rule
  mine[그 절만 고친 글로 바꾼다]:::cp
  base[코드의 기본값을 쓴다]:::cp
  hermes[지침과 도구 설명을 Hermes 에 넘긴다]:::hermes
  model{모델이 글을 읽고 판단한다}:::llm
  guard{승인, 결제, 권한, 비밀값을 서버가 확인한다}:::rule
  act[답하거나 도구를 실행한다]:::hermes
  refuse[실행하지 않는다]:::cp

  deploy --> code
  edit --> check
  check -- 다름 --> conflict --> edit
  check -- 같음 --> store --> run
  code --> changed
  changed -- 고친 글이 있음 --> choose --> store
  changed -- 고친 글이 없음 --> run
  run -- 있음 --> mine --> hermes
  run -- 없거나 읽지 못함 --> base --> hermes
  code -- 공통 지침이 아닌 지시문 --> hermes
  hermes --> model
  model -- "{도구 이름, 인자} 또는 답" --> guard
  guard -- 통과 --> act
  guard -- 거절 --> refuse

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

파랑은 관리자 화면, 초록은 Control Plane, 노랑은 Hermes 다. 마름모의 보라는 서버 규칙, 주황은 LLM 판단이고 회색은 사람이 하는 일이다. 점선 테두리의 회색은 아직 구현하지 않은 자리다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 목록, 절 화면, 미리보기 | 화면 | [화면](#화면) |
| 저장, 이력, 충돌 | Control Plane | [지금 동작](#지금-동작) |
| 실행 조립에 넣기 | Control Plane, Hermes | [지금 동작](#지금-동작) |
| 기본값이 바뀐 절 | Control Plane, 화면 | [지금 동작](#지금-동작), [화면](#화면) |

## 바꿀 흐름

지시문의 원본은 DB 하나다. 관리자의 저장과 배포가 같은 글을 고치고, 온전한 한 벌이 있을 때만 실행한다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  edit[관리자가 지시문 화면에서 아무 지시문이나 고친다]:::future
  valid{꼭 필요한 이름과 자리가 있고 읽은 버전이 지금과 같은가}:::rule
  fix[저장하지 않고 빠진 것이나 차이를 보인다]:::future
  warn{보호 문장이 바뀌었거나 없는 이름이 있나}:::rule
  confirm{무엇이 약해지는지 읽고 저장할지 정한다}:::human
  store[DB 의 원본에 새 버전으로 저장하고 판 번호를 올린다]:::future
  export[저장소의 사본으로 내보낸다. Git 이력과 빈 DB 의 첫 채우기에만 쓴다]:::future

  release[이름을 바꾼 코드가 변경 파일과 함께 배포된다]:::human
  fit{새 코드에 맞는 한 벌을 만들 수 있나}:::rule
  stop[새 서버가 뜨지 않는다. 앞 서버가 앞 글로 돈다]:::future
  seed[빈 DB 는 사본으로 처음 한 번 채운다]:::future

  start[실행을 시작하며 판 번호를 확인한다]:::future
  whole{온전한 한 벌이 있나}:::rule
  halt[실행하지 않고 알린다]:::future
  record[실행 기록에 판 번호를 남긴다]:::future
  hermes[지침과 도구 설명, 도구 결과의 안내를 Hermes 에 넘긴다]:::hermes
  model{모델이 글을 읽고 판단한다}:::llm
  guard{승인, 결제, 권한, 비밀값을 서버가 확인한다}:::rule
  act[답하거나 도구를 실행한다]:::hermes
  refuse[실행하지 않는다]:::cp
  quality[품질 평가를 돌려 앞 판과 비교한다]:::future
  back{나빠졌나}:::human

  edit --> valid
  valid -- 아님 --> fix --> edit
  valid -- 맞음 --> warn
  warn -- 있음 --> confirm
  confirm -- 돌아간다 --> edit
  confirm -- 저장한다 --> store
  warn -- 없음 --> store
  store -.-> export
  store --> start
  release --> fit
  seed --> fit
  fit -- 아님 --> stop
  fit -- 맞음 --> store
  start --> whole
  whole -- 없음 --> halt
  whole -- 있음 --> record --> hermes --> model
  model -- "{도구 이름, 인자} 또는 답" --> guard
  guard -- 통과 --> act
  guard -- 거절 --> refuse
  store --> quality --> back
  back -- 이전 버전을 골라 되돌린다 --> edit

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

서버의 승인, 결제, 권한, 비밀값 확인은 지금도 있고 이 변경으로 바뀌지 않는다. 지시문을 어떻게 고쳐도 그 칸을 지난다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 고치기, 경고와 확인 | 화면, Control Plane | [저장할 때 확인하는 것](design.md#저장할-때-확인하는-것) |
| 저장, 이력, 판 번호 | Control Plane | [저장할 곳](design.md#저장할-곳), [판 번호와 한 벌 읽기](design.md#판-번호와-한-벌-읽기) |
| 배포한 코드와 글 맞추기 | Control Plane | [코드와 글을 함께 바꾸기](design.md#코드와-글을-함께-바꾸기) |
| 새 설치와 사본 | Control Plane | [새 설치와 테스트, CI](design.md#새-설치와-테스트-ci) |
| 도구를 막을 때의 글 | Hermes plugin | [Hermes plugin 의 글](design.md#hermes-plugin-의-글) |
| 품질 평가와 되돌리기 | 화면, Control Plane | [품질 평가와 되돌리기](design.md#품질-평가와-되돌리기) |
| 읽지 못했을 때 | Control Plane, Hermes | [실패할 때](design.md#실패할-때) |

지금과 달라지는 것은 이렇다.

| | 지금 | 바꾼 뒤 |
| --- | --- | --- |
| 고칠 수 있는 글 | 공통 지침 18절 | 지시문 모두 |
| 원본 | 코드의 기본값과 그룹이 고친 글 | DB 하나 |
| 읽지 못했을 때 | 그 절만 기본값으로 실행 | 온전한 한 벌이 없으면 실행하지 않음 |
| 안전 글을 고칠 때 | 늘 같은 경고를 보임 | 바뀐 보호 문장과 약해지는 것을 보이고 확인받음 |
| 지난 실행의 글 | 저장 시각으로 짐작 | 판 번호로 찾음 |

## 멈춤과 실패

지금 흐름의 것이다. 바꿀 흐름은 [설계의 "실패할 때"](design.md#실패할-때) 가 갖는다.

- 다른 관리자가 먼저 저장했으면 `SHARED_INSTRUCTION_CONFLICT` 로 거절하고, 다시 읽은 버전으로 다시 저장한다.
- 빈 글은 `SHARED_INSTRUCTION_BLANK` 로 거절한다.
- 줄 하나를 읽지 못하면 목록 읽기가 실패하고, 실행은 그 절을 기본값으로 쓴다. DB 가 원본인 절은 기본값이 없어 마지막으로 확인한 글을 쓰고, 그것도 없으면 실행을 시작하지 않는다.
- 글자 수 경고는 저장을 막지 않는다.

## 지금 동작

저장과 실행 반영, 관리자 API, 관리자 화면이 있다.

- DB 가 원본인 열네 절은 아래 저장 방식의 예외다. `memory` 의 지시문 줄에 절마다 설치 전체의 글 하나로 두고, 이력을 20개로 자르지 않는다. 화면의 기본값 자리에는 첫 버전을 보인다.
- 공통 지침은 기본값의 `# ` 제목 줄마다 한 절이다. 본문 안의 빈 줄과 `##` 하위 제목은 그 절에 남는다. 절마다 기본값은 코드의 상수이고, 그룹이 고친 절만 `group_setting` 의 `INSTRUCTION.<열쇠>` 줄에 둔다. 모양은 [`data-schema.md`](../../../../backend/docs/data-schema.md) 의 `group_setting` 이 갖는다.
- 실행을 조립할 때마다 요청자 그룹의 줄을 읽어 고친 절만 그 글로 바꾼다. 고친 절이 없는 그룹의 글은 기본값을 이어 붙인 글과 글자까지 같다.
- 관리자 API(`/api/v1/admin/shared-instructions`)가 그룹의 절 목록, 한 절과 이력, 저장, 이력 버전이나 기본값으로 되돌리기, 기본값 바뀜 처리(새 기본값으로 바꾸기, 고친 글 유지), 실행 종류별 전체 미리보기(`preview?scope=`)를 맡는다. 미리보기는 실행 조립과 같은 함수로 만든다. 요청과 응답 칸은 설계의 "관리자 API" 가 갖는다.
- 절마다 최근 20 버전을 남기고, 화면이 읽은 `revision` 이 지금 것과 다르면 저장을 거절한다.
- 배포로 고친 글이 새 기본값과 같아진 절은 기동 때 기본값 상태로 바뀐다.

## 화면

관리자 메뉴 "비서" 의 "공통 지침" 탭(`/admin/instructions`)이다. MEMBER 역할 사용자는 관리자 영역에 들어가지 못한다.

- 목록은 절마다 넣는 실행, 상태(기본값, 고침, 기본값이 바뀜), 마지막으로 고친 사람과 때, 지금 글자 수를 보인다. 줄 하나만 읽지 못해도 목록 읽기가 실패하므로, 그때는 읽지 못한 절이 있고 비서가 저장한 글과 다른 글을 쓰고 있을 수 있다는 안내를 보인다.
- "전체 미리보기" 창은 대화 실행, 예약 작업 실행, 먼저 살펴보기 실행 가운데 하나를 고르면 저장한 글로 만든 전체 글과 글자 수를 보인다. 실행마다 바뀌는 지시와 기억 구역은 넣지 않는다.
- 절 화면(`/admin/instructions/{key}`)은 경고가 있는 절에 경고를 늘 보이고, 지금 글자 수와 기본값 대비 차이, 늘어난 글이 해당 실행마다 들어간다는 안내를 둔다. 경고는 저장을 막지 않는다.
- 다른 관리자가 먼저 저장해 충돌하면 쓰던 글을 남기고 지금 글과의 줄 단위 차이를 보인다. 다시 읽은 버전으로 다시 저장한다.
- 이력에서 버전을 고르면 지금 글이나 기본값과 줄 단위로 비교하고 그 버전으로 되돌린다. 기본값으로 되돌리기도 둔다.
- 기본값이 바뀐 절은 고칠 때의 기본값과 지금 기본값, 지금 기본값과 고친 글을 비교해 보이고 "새 기본값으로 바꾸기" 와 "고친 글 유지" 를 둔다.
- 짝인 품질 묶음이 있는 절은 그 묶음을 미리 고른 채 품질 화면과 같은 평가 시작 창을 연다. 결과는 품질 화면의 평가 기록에 보인다. 짝인 묶음이 없는 절은 품질 화면 링크만 둔다. 짝은 설계의 "절 목록" 표가 갖는다.
