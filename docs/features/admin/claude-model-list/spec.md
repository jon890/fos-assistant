# 새 Claude 모델을 코드 PR 없이 고르기 스펙

사용자 확인 전 초안이다. 구현은 사용자가 아래 "흐름" 의 그림을 승인한 뒤 시작한다.

## 목표

새 Claude 모델이 나와도 모델 이름을 추가하는 코드 PR 을 만들지 않는다.
관리자는 "모델" 화면에서 설치된 Claude Code 가 아는 모델을 바로 고르고, 목록에 없는 모델은 이름을 직접 추가한다.

완전히 새로운 모델은 대개 그 모델을 아는 Claude Code 버전이 설치돼야 돈다. 그래서 버전을 올리는 PR 과 이미지 배포는 남는다. 없어지는 것은 모델 이름, 강도, 옛 이름 변환을 코드에 적는 일이다.

## 범위

- 관리자 "모델" 화면의 Claude 범주에서 고르는 모델과 강도의 목록
- 모델 이름 직접 추가와 삭제
- 목록에서 사라진 모델, 잘못된 이름, 목록 읽기 실패의 처리
- 단계를 고르는 곳에 보이는 모델 이름
- Claude Code 버전을 올리는 PR 을 자동으로 열기

범위 밖이다.

- 공용 범주(OpenAI 등)의 모델 목록. 지금처럼 Hermes 의 목록을 쓴다
- 사용자가 모델 이름을 직접 고르기
- 기본 모델 변경. 지금의 Claude Sonnet 5.6 보통을 그대로 둔다
- 버전 올림 PR 의 자동 머지와 자동 배포
- provider 플러그인의 버전 올림. 지금처럼 따로 올린다

## 확인한 사실

2026-12-23 에 Claude Code 를 직접 실행하고 고정된 provider 플러그인 소스와 공식 문서를 읽어 확인했다.

| 사실 | 근거 |
| --- | --- |
| 목록을 내는 공식 방법이 있다. Agent SDK 의 `supportedModels()` 이고, CLI 는 `initialize` 제어 요청의 답 `models` 로 같은 값을 준다. `claude models` 같은 하위 명령은 없다 | [Agent SDK 문서](https://code.claude.com/docs/en/agent-sdk/typescript), 2.1.357 실행 |
| 항목마다 모델 id(`resolvedModel`), 설명, 받는 강도(`supportedEffortLevels`)가 있다 | 같은 문서와 실행 |
| 로그인하지 않고 외부 연결을 막아도 목록이 나온다. 모델 요청을 보내지 않고 약 0.3초 걸렸다 | 빈 설정 폴더와 연결할 수 없는 프록시로 2.1.357 실행 |
| 로그인하지 않은 목록에는 계열마다 최신 모델 하나만 있다(Opus, Fable, Sonnet, Haiku). 로그인하면 그 계정이 쓸 수 있는 옛 모델도 나온다 | 두 상태의 2.1.357 비교 |
| 로그인하지 않은 목록은 버전을 따라 바뀐다. 2.1.352 는 Sonnet 5.5, 2.1.355 는 Sonnet 5.6 을 냈다 | 네 버전 실행 |
| 확인한 날 npm 의 `stable` 은 2.1.352, `latest` 는 2.1.357 이었다. Opus 5.6 과 Sonnet 5.6 은 2.1.354 이상이 필요하다 | npm 조회, [모델 설정 문서](https://code.claude.com/docs/en/model-config) |
| 없는 모델 이름은 404 로 실패하고 비용은 0 이었다 | `claude-sonnet-9-9` 로 실행 |
| 모델이 받지 않는 강도는 그보다 낮은 지원 강도로 낮춰 실행한다. 강도 칸이 없는 Haiku 4.5 에 `high` 를 줘도 성공했다 | 같은 문서와 실행 |

로그인한 옛 버전이 새 모델을 목록에 내는지는 확인하지 않았다. 이 스펙은 그 동작에 기대지 않는다.

## 흐름

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 Claude Code, 회색은 사람이 하는 일이다. 보라 마름모는 서버 규칙이다. LLM 이 판단하는 칸은 없다.

### 지금 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  release[새 Claude 모델이 나온다]:::human
  code[선언 파일의 모델과 강도, 서버의 옛 이름 변환을 고치는 PR]:::human
  cli[Claude Code 버전을 올리는 PR 을 사람이 만든다]:::human
  deploy[머지하고 배포한다]:::human
  declared[대시보드 plugin 이 선언 파일의 모델을 낸다]:::hermes
  screen[관리자가 단계마다 모델과 강도를 고른다]:::web
  check{고른 모델과 강도가 선언에 있나}:::rule
  reject[저장을 거절한다]:::cp
  save[단계표에 저장한다]:::cp
  run[단계의 모델 이름을 그대로 실행에 넘긴다]:::cp
  claude[Claude Code 가 모델을 부른다]:::hermes

  release --> code --> deploy
  release --> cli --> deploy
  deploy --> declared --> screen --> check
  check -- 아니오 --> reject --> screen
  check -- 예 --> save --> run --> claude

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef human fill:#f5f5f4,stroke:#44403c
```

### 바꿀 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  release[새 Claude 모델과 새 Claude Code 가 나온다]:::human
  bot[버전 올림 PR 이 자동으로 열리고 CI 가 목록을 읽어 본다]:::hermes
  merge[사람과 코디네이터가 머지하고 배포한다]:::human
  read{설치된 Claude Code 에서 목록을 읽었나}:::rule
  listed[읽은 모델과 강도를 보인다]:::web
  unread[마지막 목록이나 저장된 모델만 보이고 까닭을 알린다]:::web
  add[관리자가 모델 이름을 직접 추가한다]:::web
  format{이름의 형식이 맞나}:::rule
  wrong[추가하지 않고 까닭을 보인다]:::web
  pick[관리자가 단계마다 모델과 강도를 고른다]:::web
  save[단계표와 추가한 이름을 저장한다]:::cp
  run[단계의 모델 이름을 그대로 실행에 넘긴다]:::cp
  claude{Claude 가 그 모델을 받나}:::rule
  answer[답한다]:::web
  fail[다른 모델로 넘기지 않고 실패를 알린다. 관리자에게도 알린다]:::cp

  release --> bot --> merge --> read
  read -- 예 --> listed --> pick
  read -- 아니오 --> unread --> pick
  listed --> add
  unread --> add
  add --> format
  format -- 아니오 --> wrong --> add
  format -- 예 --> pick
  pick --> save --> run --> claude
  claude -- 예 --> answer
  claude -- 아니오 --> fail -- 관리자가 다시 고른다 --> pick

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef human fill:#f5f5f4,stroke:#44403c
```

## 요구사항과 인수 조건

| ID | 요구사항 | 관측할 인수 조건 |
| --- | --- | --- |
| REQ1 | 관리자 화면의 Claude 모델과 강도는 설치된 Claude Code 에서 읽는다 | 이 저장소의 다른 파일을 고치지 않고 Claude Code 만 2.1.352 에서 2.1.355 로 바꿔 다시 띄우면 Sonnet 후보가 5.5 에서 5.6 으로 바뀐다. 목록을 읽는 동안 모델 요청은 0건이고 사용자 토큰을 쓰지 않는다 |
| REQ2 | 목록에 없는 모델은 관리자가 이름으로 추가하고 지운다 | `claude-opus-5-5` 를 추가하면 "직접 추가" 표시와 함께 후보에 보이고 단계에 저장된다. 새로고침해도 남는다. 단계가 쓰는 이름은 지울 수 없고 까닭이 보인다. 나중에 자동 목록에 나타나면 후보는 한 줄만 보인다 |
| REQ3 | 직접 추가한 이름이 틀리면 알 수 있다 | 형식이 틀린 이름(`gpt-5`, 공백, 대문자)은 추가되지 않는다. 형식은 맞지만 없는 모델로 실행하면 그 대화에 "이 모델을 지금 쓸 수 없어요. 관리자에게 알려 주세요" 가 보이고 관리자에게 알림이 간다. 다른 모델로 답하지 않는다 |
| REQ4 | 목록을 읽지 못해도 이미 정한 단계는 계속 돈다 | Claude Code 실행이 실패하게 만들면 화면에 "모델 목록을 읽지 못했어요" 와 마지막으로 읽은 목록이 보인다. 다시 띄운 뒤라 마지막 목록이 없으면 저장된 모델과 직접 추가한 모델만 보인다. 기존 단계의 대화는 실행되고 직접 추가도 된다 |
| REQ5 | 쓰고 있는 모델이 목록에서 사라져도 값을 바꾸지 않는다 | 단계에 `claude-sonnet-5-6` 을 저장하고 목록에서 빠지게 하면 화면에 "목록에 없음" 이 보인다. 다른 단계만 바꿔 저장해도 그 값이 남는다. 실행에는 저장한 이름이 그대로 간다. Claude 가 거절하면 REQ3 과 같이 알린다 |
| REQ6 | 강도를 받지 않는 모델도 고를 수 있다 | 강도 목록이 빈 모델을 고르면 강도 칸 대신 "강도 없음" 이 보이고 저장된다. 사용자 화면에는 모델 이름만 보인다. 직접 추가한 모델은 강도 지원을 모르므로 모든 강도와 "강도 없음" 가운데 고른다 |
| REQ7 | Claude Code 버전을 되돌려도 설정이 깨지지 않는다 | 2.1.355 에서 Sonnet 5.6 을 저장하고 2.1.352 로 되돌리면 저장값은 남고 "목록에 없음" 이 보인다. 다시 2.1.355 로 올리면 다시 저장하지 않아도 표시가 사라진다 |
| REQ8 | 가족 사용자는 읽기 쉬운 이름을 본다 | 단계를 고르는 곳에 `claude-sonnet-5-6` 대신 "Sonnet 5.6" 이 보인다. 이름을 만들 수 없는 모델은 id 를 그대로 보인다. "직접 추가" 와 "목록에 없음" 은 관리자 화면에만 보인다 |
| REQ9 | Claude Code 버전을 올리는 PR 은 자동으로 열린다 | npm 의 `latest` 가 고정 버전보다 높으면 일주일 안에 버전만 바꾼 PR 이 열린다. CI 가 그 버전으로 목록을 읽어 모델 id 와 강도의 모양을 확인하고, 모양이 바뀌었으면 실패한다. 사람이 머지하기 전에는 배포되지 않는다 |
| REQ10 | 저장한 모델은 관리자가 바꿀 때만 바뀐다 | 단계에 Sonnet 5.6 을 둔 채 목록에 더 새로운 Sonnet 이 나타나도 실행 모델은 5.6 이다. `claude-opus-5-5` 를 저장하면 5.6 으로 바뀌지 않는다 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 모델 목록의 출처 | 설치된 Claude Code 에서 자동으로 읽고, 없는 모델은 관리자가 직접 추가한다 | 사용자 2026-12-22 | 새 모델마다 코드 PR 을 만들지 않으려는 것이다 |
| DECISION2 | 버전 올림 | PR 은 자동으로 열고 머지는 사람과 코디네이터가 한다 | 사용자 2026-12-22 | 지금의 머지 절차를 유지한다 |
| DECISION3 | 기본 모델과 대체 모델 | Claude Sonnet 5.6 보통을 그대로 둔다. 공용 대체 모델은 두지 않고, 한도가 차면 실패로 알린다 | 사용자 | 작업 지시로 받은 기존 결정이다 |
| DECISION4 | 목록을 읽을 때의 로그인 | 로그인하지 않은 상태로 읽는다. 옛 모델은 직접 추가로 고른다 | 에이전트 제안, 사용자 확인 전 | 관리자 화면이 특정 가족의 토큰과 요금제에 따라 달라지지 않는다 |
| DECISION5 | 직접 추가한 이름의 확인 | 추가할 때 형식만 확인하고, 없는 모델은 첫 실행의 실패로 알린다 | 에이전트 제안, 사용자 확인 전 | 추가할 때 실제로 물어보려면 관리자의 구독으로 요청을 보내는 경로를 새로 만들어야 한다 |
| DECISION6 | 새 모델이 나왔을 때의 단계 | 자동으로 바꾸지 않는다 | 에이전트 제안, 사용자 확인 전 | 답의 성격과 한도 사용량이 관리자가 모르는 사이에 바뀌지 않는다 |
| DECISION7 | 가족에게 보이는 이름 | "Sonnet 5.6" 꼴로 보인다. 관리자 화면에는 id 도 함께 보인다 | 에이전트 제안, 사용자 확인 전 | [ADR-20261119 / tier-model-names](../../../adr/ADR-20261119-tier-model-names.md) 의 "저장된 값을 그대로 보인다" 를 바꾼다 |
| DECISION8 | 올릴 버전의 기준 | npm `latest` 를 주마다 확인한다 | 에이전트 제안, 사용자 확인 전 | 확인한 날 `stable` 에는 Sonnet 5.6 이 없었다. 매일 확인하면 PR 과 CI 가 잦아진다 |
| DECISION9 | 목록 읽기에 실패했을 때 | 저장소에 예비 목록을 두지 않는다 | 에이전트 제안, 사용자 확인 전 | 예비 목록도 새 모델마다 고쳐야 하고, 낡은 목록이 실패를 가린다 |

## 설계

바꿀 모듈과 API, 데이터, 검증 방법, PR 순서는 [기술 설계](design.md) 가 갖는다.

## 미결정

DECISION5, DECISION6, DECISION7 과 바꿀 흐름의 그림은 사용자 확인을 기다린다. 확인을 받으면 이 절을 "없음" 으로 바꾼다.
