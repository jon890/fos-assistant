# Hermes 실행 조회의 흐름

Control Plane 이 Hermes 의 실행을 조회해 상태를 읽고, 잃은 실행을 해제하며, 새 실행을 보내기 전에 남은 실행을 치울 때까지의 흐름이다. 지금 연동하는 Hermes 버전에서 동작하는 규칙이고, Hermes 를 새 버전으로 올리는 사람의 순서는 [README](README.md#올리는-순서) 가 갖는다.

대조: 2026-12-08 (main d4d538a55)

기능의 핵심과 처음 볼 곳은 [README](README.md) 가, v0.23.2 로 올린 변경의 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  submit[새 실행을 보내기 전에 같은 profile 의 최근 연결 실패, 시간 초과 실행을 본다]:::cp
  release[잃은 실행이면 해제한다]:::cp
  run[Hermes 가 실행을 돌린다]:::hermes
  poll[Control Plane 이 실행을 조회한다]:::cp
  state{조회한 상태}:::cp
  running[queued 는 도는 것으로 읽는다]:::cp
  lost[unknown 은 해제한 뒤 잃은 실행으로 읽는다]:::cp
  fail[turn 을 REMOTE_RUN_LOST 로 실패시킨다. 화면 문구는 연결 실패와 같다]:::web
  missing[조회에 없는 error, pending_steer, runtime 은 끝 사건으로 채운다]:::cp
  unsure[얻지 못하면 끼운 글을 전달됐는지 확인 못 함으로 둔다]:::web

  submit --> release --> run
  submit --> run
  run --> poll --> state
  state -- queued --> running --> poll
  state -- unknown --> lost --> fail
  state -- 칸이 없음 --> missing
  missing -.-> unsure

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 새 실행 전의 해제 | Control Plane | [현재 실행 조회](#현재-실행-조회) |
| 상태 읽기와 잃은 실행 | Control Plane | [현재 실행 조회](#현재-실행-조회) |
| 조회에 없는 칸 채우기 | Control Plane | [현재 실행 조회](#현재-실행-조회) |

## 멈춤과 실패

- 잃은 실행은 `REMOTE_RUN_LOST` 로 끝나고, 사용자는 연결 실패와 같은 문구를 본다.
- 끝 사건으로도 칸을 채우지 못하면 끼운 글은 "전달됐는지 확인 못 함" 으로 남는다.

## 현재 실행 조회

Hermes 의 상태와 사건 이름은 `backend/core/src/main/java/com/bifos/assistant/hermes/infra/` 가 옮긴다. application 은 Hermes 문자열을 보지 않는다.

- `queued` 는 도는 것으로, `unknown` 은 해제한 뒤 잃은 실행으로 읽는다. 잃은 turn 은 `REMOTE_RUN_LOST` 로 실패하고 화면 문구는 연결 실패와 같다
- 조회에 없는 `error`, `pending_steer`, `runtime` 은 끝 사건으로 채우고, 얻지 못하면 끼운 글을 「전달됐는지 확인 못 함」 으로 둔다
- 새 실행을 보내기 전에 같은 profile 의 최근 연결 실패·시간 초과 실행을 잃은 것이면 해제한다(`LostRunRelease`)

규칙과 근거는 [Hermes 계약](../../../../hermes/docs/contract/runs-api.md#v0232-의-session-대기열) 의 "v0.23.2 의 session 대기열" 과 [ADR-061](../../../../backend/docs/adr/ADR-061-control-plane-이-다시-뜨면-남은-실행의-상태를-hermes-에-물어-정하고-아직-도는-실행에는-다시-붙는다.md) 이 갖는다.
