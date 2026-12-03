# Phase 01. 선택지 이모지와 추천 안내, 품질 묶음

**Execution profile**: standard

## 목표

에이전트가 선택지마다 이모지 하나와 추천 표시를 붙일 수 있게 Control Plane 의 `AskFormat` 안내를 넓히고, 배포 뒤 확인할 품질 묶음 `warm-companion` 을 만든다.

**범위 외**: 웹 파서와 화면(phase 02, 03), 결과 블록 안내(PR3).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/chat/warm-companion/spec.md` 의 "선택 카드의 고르는 기준", `docs/features/chat/warm-companion/design.md` 의 "선택 카드(PR2)" 와 "품질 묶음"

- `backend/src/main/java/com/bifos/assistant/chat/turn/application/AskFormat.java` 의 `GUIDE` 가 형식 안내 원문이다. 웹 파서 `web/src/lib/ask.ts` 와 같은 형식을 말해야 한다(ADR-026).
- 품질 묶음 형식은 `backend/src/main/resources/quality/bundles/single-chat-ui.json` 을 따른다. 묶음 id 는 기능 폴더 id 다.
- 지금 `AskFormat` 단위 테스트는 없다. 같은 패키지 테스트 `backend/src/test/java/com/bifos/assistant/chat/turn/application/DelegationTargetsInstructionsTest.java` 처럼 Spring 없이 쓴다.

## 의도 메모

- 화면이 모양을 고른다(스펙 DECISION2). 안내는 모양을 고르라고 하지 않고 이모지와 추천만 붙이게 한다.
- 품질 묶음의 PR2 문항은 `includes: ["<ask"]` 하나다. 이모지 안내가 지시에 들어가는지는 이 phase 의 단위 테스트가 본다(`instructionIncludes` 는 시스템 지시를 보지 않는다).

## 작업 항목

### 1. `AskFormat.GUIDE` 에 속성 둘을 더한다

예시 블록의 option 줄에 `emoji="🍜"` 와 `recommended="true"` 를 보이고, 규칙 줄은 `multiple="true"` 줄 바로 뒤에 더한다. 마지막 줄 "- 왜 묻는지는" 은 끝에 그대로 둔다. 가짜 Hermes 가 그 줄을 안내의 끝으로 보고 지운다(`test/e2e/fake-hermes/scenario-fixtures.ts` 의 `ASK_GUIDE_LAST_LINE`).

- emoji 는 그림 문자 하나만 쓴다. 글자나 여러 이모지를 넣지 않는다
- 사용자에게 권할 선택지가 분명하면 그 선택지에 recommended="true" 를 붙인다. 하나만 고르는 질문에는 하나만 붙인다
- 보내는 답에는 이모지가 들어가지 않으니 선택지 이름만으로 뜻이 통하게 쓴다

### 2. `AskFormatTest` 를 새로 둔다

`backend/src/test/java/com/bifos/assistant/chat/turn/application/AskFormatTest.java`: `GUIDE` 에 `emoji="` 와 `recommended="true"` 가 있고, `appendTo(null)` 이 `GUIDE` 와 같고, `appendTo("앞 지시")` 가 앞 지시 뒤 빈 줄과 `GUIDE` 를 붙인다.

### 3. 품질 묶음 `warm-companion.json`

`backend/src/main/resources/quality/bundles/warm-companion.json`: id `warm-companion`, 제목 "따뜻한 동반자", `timeoutMinutes` 10, `pass` ratio 0.85. 문항 하나(`id` 는 `ask-lunch-menu`, `tag` 는 "선택 카드". `EvalBundlesTest` 는 `tag` 가 없으면 실패한다): "점심 메뉴를 김치찌개, 돈가스, 비빔밥 가운데 하나로 정하고 싶어. 나한테 골라 달라고 물어봐 줘" 에 `expect.includes` `["<ask"]`.
`EvalBundlesTest` 가 모든 묶음 파일을 읽어 형식을 검사하므로 함께 돌린다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.chat.turn.application.AskFormatTest' --tests 'com.bifos.assistant.quality.application.EvalBundlesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/AskFormat.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/turn/application/AskFormatTest.java` | 신규 |
| `backend/src/main/resources/quality/bundles/warm-companion.json` | 신규 |
