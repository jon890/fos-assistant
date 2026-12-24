# 브라우저 공통 요령 흐름

비서가 공통 요령을 읽고 화면에서 일한 기록이 관리자 품질 화면과 고침 제안에 닿는 흐름이다.

대조: 2026-12-08 (main fb0fb8a60)

기능 개요와 남은 운영 확인은 [README](README.md), 요구는 [스펙](spec.md), 기록과 판정 방식은 [설계](design.md)에 있다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  start[비서가 화면 도구를 쓰려 한다]:::hermes
  earlier{같은 대화의 앞 루트 실행에서 읽었나}:::hermes
  read[공용 본문에 내 overlay 를 붙여 돌려주고 읽기를 기록한다]:::cp
  work[비서가 요령을 참고해 화면에서 일한다]:::hermes
  visit[성공한 화면 도구가 공통 항목의 방문을 기록한다]:::cp
  propose[비서가 새로 알아낸 요령이 있으면 공용 고침을 제안한다]:::hermes
  edit[관리자가 공통 원문을 고치거나 제안을 반영한다]:::web
  measure[첫 화면 호출과 읽기 기록의 순서를 판정한다]:::cp
  quality[관리자가 품질 화면에서 주별 비율을 본다]:::web
  bundle[평가 묶음이 문항의 읽기 순서를 확인한다]:::cp

  start --> earlier
  earlier -- 예 --> work
  earlier -- 아니오 --> read --> work
  work --> visit --> propose --> edit
  work --> measure --> quality
  measure --> bundle

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
```

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 공통 요령 읽기 | Hermes, Control Plane | [읽기 도구](design.md#읽기-도구), [지침과 따르는 순서](design.md#지침-한-줄과-따르는-순서) |
| 화면 조작과 안전 판정 | Control Plane | [에이전트의 내 브라우저 조작](../agent-browser/flow.md) |
| 공통 요령 제안과 편집 | Hermes, Control Plane, 화면 | [고침 제안](design.md#고침-제안), [공용 파일 편집](../../memory/task-knowledge/flow.md#공용-파일-편집), [공용 제안 검토](../../memory/task-knowledge/flow.md#공용-제안-검토) |
| 주별 집계와 평가 | Control Plane, 화면 | [읽은 비율](design.md#읽은-비율), [품질 묶음](design.md#품질-묶음) |

## 멈춤과 실패

- 예약 작업, 먼저 살펴보기, 맡은 에이전트는 실행마다 읽는다. 탭 목록 보기와 탭 닫기는 공통 요령을 먼저 읽어야 하는 화면 도구에 들지 않는다.
- 화면 도구가 보안이나 승인 경계에서 멈추면 브라우저 도구의 판정을 따른다. 요령을 따라도 길을 찾지 못하면 읽은 파일과 막힌 곳을 남긴다.
- 중계 호출의 실제 이름을 알 수 없어 읽기 순서를 가릴 수 없는 실행은 [읽은 비율](design.md#읽은-비율)의 판정 못 한 수로 보인다.
