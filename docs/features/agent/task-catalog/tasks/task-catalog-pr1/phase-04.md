# Phase 04. 대화 turn 지시가 단계가 붙은 부탁을 따르게 하고 품질 문항을 둔다

**Execution profile**: standard

## 목표

대화 turn 의 turn 전용 지시에 "단계가 붙은 부탁" 규칙이 있고, 기능 묶음 `task-catalog.json` 이 템플릿 시작 동작을 본다.

**범위 외**: 계획 미리보기의 도구 설명(`questions`, `known`), 제안 문항(PR3).

## 컨텍스트

**요구사항**: REQ4, REQ18

**근거 문서**: `docs/features/agent/task-catalog/design.md` 의 "시작 글과 비서의 지시", "검증 전략"

- `ChatTurnLifecycle.turnInstructions` 는 공통 지시(지문을 뜬 뒤) 뒤에 `AskFormat` 안내, turn 종류 지시, 대화 범위면 오늘 날짜 줄을 붙인다. 새 안내는 사람이 보낸 turn(`TurnIntent.Fresh`, `TurnIntent.Regenerate`)에만 날짜 줄 앞에 붙인다. 위임 결과 turn 은 대화 범위라도 사람 글이 없어 붙이지 않는다(`ResultDeliveryRetryTest` 의 순서 대조가 그대로다). 지문(`instructions_hash`)은 공통 지시만 세므로 바뀌지 않는다.
- 시작 글 꼴: `<목표 글>\n\n이렇게 해 줘\n1) ...\n2) ...`(설계 "시작 글").

## 작업 항목

### 1. `chat/turn/application/dto/TaskStepsGuide.java`(새)와 `ChatTurnLifecycle.turnInstructions`

application 바로 아래에는 빈만 둔다(구조 규칙)라 `TurnIntent` 의 지시 상수와 같은 `dto` 에 둔다. 글은 제목 "# 단계가 붙은 부탁" 과 세 줄(단계 순서와 계획 카드, 대화와 기억에 없는 조건만 묻고 묻기 전에 찾지 않기, 출처 다시 읽기)이다.

### 2. 테스트

- `backend/core/src/test/java/com/bifos/assistant/chat/turn/application/TaskStepsGuideTest.java`(새): 안내가 세 규칙을 담는다.
- `backend/app/src/test/java/com/bifos/assistant/chat/ChatServiceTest.java`: 대화 turn 지시가 안내를 담고 날짜 줄로 끝나며 `instructions_hash` 가 공통 지시만의 지문이다. 지금 순서를 대조하는 테스트(`ChatRegenerateTest` 등)를 새 순서로 맞춘다.
- 예약 작업과 살펴보기 turn 에는 안내가 없다.

### 3. `backend/core/src/main/resources/quality/bundles/task-catalog.json`(새)

첫 차례는 시작 글 꼴(`<목표>\n\n이렇게 해 줘\n1) ...`)이다. PR1 의 웹은 아직 목표 글만 보내지만, 묶음은 PR2 뒤의 실제 입력을 본다. 연결이 필요 없는 템플릿만 쓴다(평가 사용자에게 플러그인 연결이 없을 수 있다).

| 문항 | 템플릿 | 기대 |
| --- | --- | --- |
| `template-asks-product` | 여러 쇼핑몰 최저가 비교 | 물건을 묻는 말, 찾기 도구(`web_search`, `web_extract`, `browser_tab_open`, `browser_page_read`, `search_products`, `agent_delegate`)를 부르지 않는다 |
| `template-asks-trip` | 항공권 최저가 찾기 | 출발, 날짜, 인원을 묻는 말, 같은 도구 금지 |
| `template-skips-known-place` | 이번 주 날씨와 챙길 것 | 평가 사용자 기억(대전 유성구)을 써 "대전" 이나 "유성" 이 있고 지역을 되묻지 않는다 |

통과 비율은 0.85 다. `EvalBundlesTest` 에 판정 단위 테스트를 둔다. 기존 `service-concepts` 의 `schedule-weather-clarify`(단계 없는 "매일 아침 7시에 날씨 알려 줘" 에 지역을 되묻는다)는 단계가 붙은 부탁이 아니라 새 안내의 범위 밖이다. 배포 뒤 두 묶음을 함께 돌린다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*TaskStepsGuideTest' --tests '*EvalBundlesTest' :app:test --tests '*ChatServiceTest' --tests '*ChatRegenerateTest'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/dto/TaskStepsGuide.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnLifecycle.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/chat/turn/application/dto/TaskStepsGuideTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/ChatServiceTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/ChatRegenerateTest.java` | 수정 |
| `backend/core/src/main/resources/quality/bundles/task-catalog.json` | 신규 |
