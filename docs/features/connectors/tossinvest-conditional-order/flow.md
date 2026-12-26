# 토스증권 조건주문의 흐름

사용자가 대화에서 조건주문을 만들거나 취소해 달라고 한 때부터 준비, 승인 카드, 토스로 한 번 보내기를 거쳐 결과를 대화에 전할 때까지의 흐름이다.

대조: 2026-12-08 (main d0c3a1657)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[사용자가 대화에서 조건주문을 부탁한다]:::web
  prepare[모델이 prepare_trade 에 create_conditional_order 나 cancel_conditional_order 를 넣는다]:::hermes
  guard{key 파일, 계좌 허용 목록, 같은 주문 판별}:::cp
  refuse[줄 없이 막거나 일반 주문과 같은 거절 문구]:::cp
  expiry[만료일이 없으면 KST 오늘부터 1년 뒤를 넣는다]:::cp
  card[승인 카드가 계좌, 조건, 만료일을 보인다]:::web
  approve{사용자가 승인하는가}:::web
  send[토스에 한 번 보낸다]:::plugin
  outcome{토스 답}:::cp
  ok[결과를 대화에 전한다]:::cp
  rejected[공식 거절이나 409 already-processing 은 실패로 끝내고 까닭을 전한다]:::cp
  consent[고액 동의가 필요하면 사용자가 원할 때 경고가 있는 새 카드를 만든다]:::web
  unknown[결과를 모르면 다시 보내지 않는다]:::cp

  ask --> prepare --> guard
  guard -- 막힘 --> refuse
  guard -- 통과 --> expiry --> card --> approve
  approve -- 예 --> send --> outcome
  outcome -- 성공 --> ok
  outcome -- 거절 --> rejected
  outcome -- 고액 동의 요구 --> consent --> card
  outcome -- 모름 --> unknown

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 준비와 여는 동작 | Hermes, Control Plane | [요구](#요구), [주문 전 확인](#주문-전-확인) |
| 만료일 | Control Plane | [만료일](#만료일) |
| 승인 카드 | 화면 | [승인 카드](#승인-카드) |
| 전송과 거절 | 플러그인, Control Plane | [거절과 고액 동의](#거절과-고액-동의) |

## 멈춤과 실패

- 살펴보기 트리 안의 준비 호출은 줄 없이 막힌다.
- 같은 조건주문이 승인 대기나 실행 중, 결과 모름이면 일반 주문과 같은 거절 문구로 막힌다.
- 표시를 열 수 없는 줄에는 거절만 남는다.
- 정정은 열지 않는다. 고치기는 취소 결과를 확인한 뒤 새로 만든다.

## 요구

운영에서 조건주문을 만들고 취소한다. 모델은 일반 주문과 같은 준비 도구 `prepare_trade` 에 `create_conditional_order` 나 `cancel_conditional_order` 를 넣어 부르고, 사용자가 카드에서 승인한 뒤에만 토스에 한 번 보낸다. 조회는 `list_conditional_orders`, `get_conditional_order` 가 한다.
정정은 열지 않는다. 운영 서버와 `assistant.json` 에 정정 도구가 없고 준비 도구도 정정을 받지 않는다. 고치기는 플러그인 스킬이 취소 결과를 확인한 뒤 새로 만들게 한다. 정정 도구는 테스트 entry 에만 있다.
토스 앱에서 건 조건주문(목표 수익률 기준 포함)도 조회한 번호로 취소한다. 목표 수익률 기준 조건주문은 새로 만들지 않는다. 공개 API 가 감시가 기준만 받기 때문이다.

열 동작은 플러그인 선언(`execution_guard.operations` 와 `kinds`)이 정한다. 금융 준비, 승인, claim 이 그 선언과 대조한다. 결정은 [ADR-20261013 / financial-order-opening](../../../adr/ADR-20261013-financial-order-opening.md) 의 2026-12-04 개정 절이 갖는다.
도구와 계약, 테스트가 확인한 범위는 [토스증권 플러그인](../tossinvest-connector/flow.md) 의 "조건주문 REST 쓰기의 구현 보완안" 부터 "실제 DB producer 왕복" 까지가 갖는다.

## 주문 전 확인

준비, 승인, claim 은 key 파일과 계좌 허용 목록을 확인한다. 시장가 조건주문은 준비 결과에 주문가가 없어도 금액을 이유로 막히지 않는다. 남아 있던 상한 변경 승인 줄은 마이그레이션이 기한을 당겨 만료 처리한다. [ADR-20261201 / financial-no-limits](../../../adr/ADR-20261201-financial-no-limits.md)가 결정의 근거를 갖는다.
살펴보기 트리 안의 준비 호출은 줄 없이 막히고, 같은 조건주문이 승인 대기나 실행 중, 결과 모름이면 일반 주문과 같은 거절 문구로 막힌다.

## 만료일

사용자가 만료일을 말하지 않으면 준비가 KST 오늘부터 달력상 1년 뒤(그날이 없으면 그 달 말일)를 넣는다. 그 사실은 정규화 기록의 맨 끝(`before: null`)에 남고 카드의 만료일 행에 "기본값 1년 (날짜)" 로 보인다. 표기 변경 행과 합쳐도 카드의 16행 상한을 넘지 않게 따로 행을 두지 않는다. 기본 만료일도 같은 주문 판별에 들어간다.

## 승인 카드

저장된 조건주문 준비 결과를 읽으면 실행 계좌와 조건, 주문 상태와 안내를 승인 카드에 표시한다. 표시를 열 수 없는 줄에는 거절만 남는다.

표시와 호환성의 확인 사례는 [기술 설계의 검증 전략](design.md#검증-전략)에서 다룬다.

## 거절과 고액 동의

토스가 공식 거절하면 대화에 이유를 전한다. 조건주문의 정정과 취소에 토스가 409 `already-processing`(상태가 바뀌어 바꾸지 못함)으로 답하면 실패로 끝나 사용자가 다시 부탁하면 새 카드를 만들 수 있다. 일반 주문의 같은 코드는 결과 모름이다.
토스가 고액 동의를 요구하면 사용자가 원할 때 경고가 있는 새 카드를 만든다. 일반 주문과 조건주문 만들기 모두 그 카드의 승인 원문에만 동의가 들어간다. 배포 전에 저장한 일반 주문은 기존 카드로 볼 수 있다.

토스가 처리 중이라고 답하는 등 실행 결과를 모르면 같은 주문을 다시 보내지 않는다. 토스가 준 설명이 있으면 대화에 함께 전한다. [외부 서비스 오류 전달 결정](../../../../connectors/docs/adr/ADR-20261201-connector-upstream-rejection.md)이 저장과 전달 방식을 갖는다.
