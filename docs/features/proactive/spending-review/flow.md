# 월말 지출 리뷰 흐름

가계부를 연결한 때부터, 말일 저녁의 리뷰가 기본 대화에 남고 사용자가 승인한 절감 목표를 아침 브리핑이 다시 비교할 때까지의 흐름이다.

대조: 2026-12-07 (main b4065e16b)

기능의 핵심과 배포 뒤 확인은 [README](README.md) 가, 합의한 변경과 단계는 [스펙](spec.md)과 [기술 설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  connect[사용자가 가계부를 연결한다]:::web
  declare[가계부 플러그인이 말일 지출 리뷰 작업을 선언한다]:::plugin
  task[예약 작업 말일 지출 리뷰가 켜진 채 생긴다]:::cp
  unlink[연결을 끊으면 멈추고 다시 연결하면 다시 켠다]:::cp
  fire[매달 말일 저녁에 발화한다]:::cp
  agent[가계부 연결이 붙은 전문 에이전트에게 가계부 스킬로 맡긴다]:::cp
  review[월말 리뷰 절차가 계산 스크립트의 숫자로 리뷰와 목표 제안을 쓴다]:::hermes
  answer[기본 대화에 답 하나와 웹 푸시 한 줄]:::web
  card[목표 저장 승인 카드]:::web
  goal[승인하면 가계부의 가족 단위 월 목표에 저장한다]:::plugin
  brief[아침 브리핑이 목표의 80% 를 넘은 항목 한 줄을 받는다]:::plugin

  connect --> declare --> task --> fire --> agent --> review --> answer --> card --> goal --> brief
  connect -.-> unlink -.-> task

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 연결과 작업 수명 | Control Plane, 플러그인 | [요구](#요구), [예약 작업 흐름의 연결이 만든 작업](../schedule/flow.md#연결이-만든-작업) |
| 발화와 리뷰 | Control Plane, Hermes | [요구](#요구) |
| 목표 저장 | 화면, 플러그인 | [요구](#요구), [플러그인 도구 정책](../../connectors/connector-policy/README.md) |
| 브리핑에서 비교 | 플러그인 | [브리핑 줄](../briefing-lines/README.md), [먼저 살펴보기 흐름의 아침 브리핑](../proactive/flow.md#아침-브리핑) |

## 멈춤과 실패

- 연결이 붙은 에이전트가 없으면 발화는 `SKIPPED`(`AGENT_UNAVAILABLE`), 카탈로그를 읽지 못하면 `FAILED` 다.
- 작업 수 상한에 닿으면 작업을 만들지 않고 연결 화면이 알린다.
- 줄일 항목이 없으면 목표를 내지 않는다. 사용자가 승인하지 않으면 목표는 저장되지 않는다.

## 요구

이 기능은 두 저장소에 걸친다. fos-assistant 는 가계부라는 이름을 모르고 플러그인 선언을 읽는 범용 흐름만 갖는다. 리뷰 절차, 목표 계산, 80% 판정은 가계부 플러그인과 가계부 서버(fos-accountbook)가 갖는다.

- 가계부를 연결하면 그 사용자의 예약 작업 "말일 지출 리뷰"(매달 말일 20:00, 서비스 시간대)가 켜진 채 생긴다. 가계부 플러그인이 `scheduled_tasks` 로 선언한 작업이다. 사용자는 작업 화면에서 보통 작업처럼 시각을 바꾸고 멈추고 지운다. 연결을 끊으면 멈추고 다시 연결하면 다시 켠다. 생성과 수명, 발화 규칙은 [예약 작업 흐름](../schedule/flow.md)의 "연결이 만든 작업" 이 갖는다.
- 발화하면 가계부 연결이 붙은 전문 에이전트에게 가계부 스킬로 맡기고, 입력 끝에 이번 실행 시각과 직전 실행 시각을 붙인다. 결과는 기본 대화에 답 하나로 남고 웹 푸시 한 줄이 간다.
- 리뷰 내용은 가계부 스킬의 월말 리뷰 절차(fos-accountbook `plugin/skills/accountbook-api/references/month-end-review.md`)가 정한다. 카테고리별 합계, 전월 대비와 평소 대비, 예산 초과, 목표 대비, 줄일 항목과 까닭, 다음 달 목표 제안을 계산 스크립트의 숫자로 쓰고, 마감 전이면 그렇다고 밝힌다. 줄일 항목이 없으면 목표를 내지 않는다.
- 목표는 가계부의 가족 단위 월 목표에 저장한다. 리뷰 끝에 목표 저장 도구 `update_monthly_goals` 의 승인 카드가 뜨고, 사용자가 승인해야 저장된다. 금액을 고치면 고친 카드가 앞 카드를 거절로 닫는다(도구 선언 `pending: "replace"`, [플러그인 도구 정책](../../connectors/connector-policy/README.md)의 "승인이 필요한 호출"). 달 중간에 "이번 달 외식 목표 20만 원" 처럼 대화로 정해도 같은 카드를 쓴다. 가계부 예산 한도는 바뀌지 않는다.
- 아침 브리핑은 가계부의 줄 도구 `get_briefing_lines` 로 이번 달 목표의 80% 를 넘은 항목을 한 줄로 받는다. 사용자가 "아침 브리핑" 화면에서 가계부를 켜 둔 동안만 받고, 다른 고를 것이 없어도 그 줄로 브리핑 답과 푸시가 생긴다. 공통 장치는 [브리핑 줄](../briefing-lines/README.md)과 [아침 브리핑](../proactive/flow.md#아침-브리핑)이 갖는다.
- 사용자가 대화에서 지출 리뷰를 부탁하면 같은 월말 리뷰 절차로 답한다.
