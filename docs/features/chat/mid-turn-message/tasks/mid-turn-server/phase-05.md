# Phase 05. 맡긴 일 구역을 입력 앞에 둔다

**Execution profile**: standard

## 목표

설정이 켜진 사용자의 대화 turn 에 이 대화의 끝나지 않은 맡긴 일 목록(카드 열쇠, 제목, 상태, 하위 작업, 기다리는 질문)을 입력 앞 구역 하나로 준다(스펙 DECISION23, REQ7). 꺼져 있으면 지금 "카드에서 답을 기다리는 질문" 구역 그대로다.

**범위 외**: 품질 묶음(phase 06).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/chat/mid-turn-message/design.md` 의 "맡긴 일 구역"

- 지금 구역: `chat/turn/application/WaitingAsksInstructions.appendTo` 가 지침 끝에 넣고 `ChatTurnRunner` 가 먼저 살펴보기를 뺀 turn 에서 부른다.
- 입력 앞 자리: `ChatTurnRunner` 의 `input = artifacts.agentPreamble(...) + questionInput(context, lead, ...)` 에서 `lead`(대화방 요약 단락) 앞이다. 첫 응답 개선 작업(#1467)이 기억 구역을 입력 앞으로 옮긴 같은 원칙이다.
- 목록은 phase 03 의 `OpenWorksSource.openWorks` 다.

## 작업 항목

#### 1. `OpenWorksInput`(chat/turn)

`MidTurnSwitch.enabledFor(user)` 가 참이면 지침 끝 구역을 넣지 않고 입력 앞 구역을 만든다. 머리말은 설계 표의 "지시"(멈추라는 말이면 `agent_stop`, 범위나 조건을 바꾸는 말이면 `agent_status` 와 `agent_delegate_steps` 의 `replaces`, 질문의 답이면 질문 카드, 무관하면 건드리지 않음, 이 목록이 지금 상태이고 앞 차례의 목록은 지난 상태)이고, 목록은 `ExternalData.wrap` 으로 감싼다. 읽기에 실패하면 구역을 빼고 경고 로그만 남긴다.

### 2. 테스트

`OpenWorksInputTest`(드는 카드, 받는 차례, 입력 앞 자리, 감싸기, 꺼지면 지금 구역, 읽기 실패).

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*OpenWorksInput*' --tests '*WaitingAsks*' --tests '*ChatTurnRunner*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/OpenWorksInput.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/chat/turn/application/OpenWorksInputTest.java` | 신규 |
