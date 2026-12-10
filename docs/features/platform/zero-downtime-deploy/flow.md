# 무중단 배포 흐름

운영 배포가 받지 않기를 켠 때부터, 새 실행을 막고 끊길 일이 없어지기를 기다린 뒤 서버를 내리고, 새 서버가 받지 않기를 풀 때까지의 흐름이다. 운영 배포가 이 계약을 부르는 절차와 값은 운영 저장소가 갖는다.

대조: 2026-12-08 (main 9dab03e8e)

기능의 핵심과 처음 볼 곳은 [README](README.md) 가, 합의한 요구와 결정은 [스펙](spec.md), 구조와 경계는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  open[운영 배포가 서비스 토큰으로 받지 않기를 켠다]:::cp
  gate[새 실행을 여는 요청은 409 SERVICE_UPDATING, 예약 발화와 사건 감지는 시작하지 않는다]:::cp
  composer[화면은 글과 사진을 입력창에 남기고 업데이트 중이라고 알린다]:::web
  poll{조회할 때 끊길 일이 남았나}:::cp
  waiting[WAITING 과 남은 시간을 답한다]:::cp
  aborted[켠 지 정한 시간이 지나면 접고 다시 받는다]:::cp
  drained[처음 0 이면 DRAINED. 다음 turn 도 열지 않고 저장한 채 둔다]:::cp
  down[서버가 받은 짧은 요청을 마치고 열린 SSE 를 먼저 끝낸다]:::cp
  reconnect[화면이 재연결로 다시 붙는다]:::web
  release[운영 배포가 받지 않기를 풀고 저장한 다음 turn 을 다시 깨운다]:::cp
  auto[DRAINED 뒤 정한 시간 안에 풀지 않으면 서버가 풀고 관리자에게 알린다]:::cp

  open --> gate --> poll
  gate -.-> composer
  poll -- 남음 --> waiting --> poll
  waiting -.-> aborted
  poll -- 없음 --> drained --> down --> reconnect
  down --> release
  drained -.-> auto

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane 이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 켜기, 조회, 풀기 | Control Plane | [받지 않기](#받지-않기) |
| 막는 요청과 끊길 일 | Control Plane | [막는 것](#막는-것) |
| 입력창의 안내 | 화면 | [화면](#화면) |
| 서버 내리기 | Control Plane, 화면 | [내려갈 때](#내려갈-때) |

## 멈춤과 실패

- 끊길 일이 정한 시간 안에 없어지지 않으면 이번 배포를 접고(`ABORTED`) 다시 받는다.
- 끊길 일이 없다고 답한 뒤 풀지 않으면 서버가 풀고 모든 그룹의 관리자에게 알림을 남긴다.
- 받지 않기는 DB 에 있어 Control Plane 이 다시 떠도 이어진다.

## 받지 않기

운영 배포는 서비스 토큰으로 세 요청을 부른다. 경로와 답의 모양은 설계의 "운영 저장소에 넘길 계약" 이 갖는다.

- 켜기는 `deploy_pause` 에 열린 줄 하나를 만든다. 강제 표시면 곧바로 끊길 일이 없다고 답한 상태다. 이미 열려 있으면 같은 번호의 지금 상태를 돌려주고 강제 표시는 보지 않는다
- 조회는 끊길 일을 종류별로 세어 기다리는 중이면 `WAITING` 과 남은 시간을, 처음 0 이면 `DRAINED` 를 답한다. 켠 지 3분이 지나도 기다리는 중이면 접고(`ABORTED`) 다시 받는다
- 풀기는 그 줄을 닫는다. 이미 닫힌 번호도 성공으로 답한다
- `DRAINED` 뒤 15분이 지나도 풀지 않으면 서버가 풀고 모든 그룹의 관리자에게 `DEPLOY_NOT_RELEASED` 알림을 남긴다. 그 번호의 조회는 `RELEASED` 로 답한다
- 열린 줄은 DB 에 있어 Control Plane 이 다시 떠도 받지 않기가 이어진다

## 막는 것

| 갈래 | 기다리는 중 | 끊길 일 없다고 답한 뒤 |
| --- | --- | --- |
| 사람과 관리자의 실행을 여는 요청(`@OpensRun`) | 409 `SERVICE_UPDATING` | 409 `SERVICE_UPDATING` |
| 예약 발화, 사건 감지, 추천 질문 | 시작하지 않음 | 시작하지 않음 |
| 대기 메시지, 위임 결과, 승인 결과의 다음 turn | 연다 | 열지 않고 저장된 채 둔다. 풀리면 기동 뒤 깨우기를 다시 한다 |

중지, 조회, 대기 글 삭제, 로그인 카드 요청, 돌던 에이전트의 도구 호출은 막지 않는다.
Hermes 에 제출하는 네 자리는 끊길 일이 없다고 답한 뒤의 제출을 오류 로그와 함께 거절한다.

끊길 일은 도는 실행 줄, 열린 turn 자리, Hermes 에 보낸 중지가 확인되지 않은 실행, 도는 예약 발화, 곧 전할 위임과 승인 결과, 실행 중인 승인한 외부 호출, 진행 중인 배포 뒤 확인과 평가, 갈래를 지나 아직 이들에 잡히지 않은 시작이다.

## 화면

409 `SERVICE_UPDATING` 은 시작 전 거절이라 글과 사진이 입력창에 남고 "업데이트 중이에요. 잠시 뒤 다시 보내 주세요." 를 보인다.
Control Plane 이 재시작하는 틈의 연결 거절도 웹 서버가 같은 응답으로 바꾼다.
조회와 SSE 의 연결 거절은 같은 코드의 503 으로 바꿔 화면이 다시 붙게 한다.

## 내려갈 때

`server.shutdown=graceful` 로 이미 받은 짧은 요청은 마저 끝낸다. 열린 SSE 는 웹 서버의 정상 종료보다 먼저 `SseShutdown` 이 끝내고, 화면은 재연결로 다시 붙는다.
