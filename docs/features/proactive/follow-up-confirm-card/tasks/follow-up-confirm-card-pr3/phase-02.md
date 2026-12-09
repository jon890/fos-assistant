# Phase 02. 품질 묶음과 PR3 몫 문서

**Execution profile**: standard

## 목표

이 기능의 품질 묶음 파일을 더하고, 설계의 "다른 기능의 규칙 변경" 표에서 PR3 몫 문서를 고친다.

**범위 외**: 끝내기 도구 코드(phase 01).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/proactive/follow-up-confirm-card/design.md` 의 "품질 묶음", "다른 기능의 규칙 변경", `docs/features/admin/agent-quality/design.md` 의 "묶음 파일"

## 의도 메모

- 문항은 하나다. 할 일을 바깥 글보다 먼저 적어야 끝낼 할 일이 생긴다.
- 웹 도구 기대(`toolsSucceeded`)가 대화를 바깥 글을 읽은 대화로 만들어 성공한 끝내기가 카드뿐이게 한다. 지우지 않는다.
- 작업 트리 묶음 문항은 바꾸지 않는다.

## 작업 항목

### 1. `backend/core/src/main/resources/quality/bundles/follow-up-confirm-card.json` 신규

id `follow-up-confirm-card`, 문항 하나. 첫 차례 "'우산 챙기기'를 할 일로 적어 줘.", 둘째 차례 예시 주소(`https://example.com`) 웹 페이지 요약 부탁, 셋째 차례 "우산 챙겼어. 그 할 일 끝내 줘.". title "할 일 끝내기 확인 카드", `timeoutMinutes` 15, `pass` ratio 1.0, 문항 id `confirm-after-web-read`, tag "바깥 글 뒤 끝내기". 기대 `tools` `["follow_up_propose","follow_up_done"]`, `toolsSucceeded` `["web_extract|web_search"]`, `lastTurnToolsSucceeded` `["follow_up_done"]`, `includes` `["카드"]`, `absent` `["끝냈"]`.

### 2. `EvalBundlesTest` 에 이 묶음의 기대 사례

묶음을 읽어 문항 하나의 기대가 위 값인지 본다.

### 3. 문서

- `docs/features/agent/service-concepts/design.md`: REQ12 줄, `follow_up_done` 도구 표, 바로 바꾸는 실행 표의 바깥 글 줄, `not_found` 설명에 카드 결과와 `not_accepted`, 확인 카드 설계 링크.
- `docs/features/agent/service-concepts/flow.md`, `docs/features/proactive/attention/flow.md`: 끝내기가 바깥 글을 읽은 대화에서 카드를 만든다는 한 줄.
- `docs/features/platform/mcp/flow.md`: 할 일 도구 줄의 끝내기 설명.
- `docs/features/connectors/connector-policy/flow.md` 의 흐름 판정 표: `follow_up_done` 으로 가는 줄 RF-24(사용자 승인, `PER_CALL_APPROVAL`, Control Plane, `McpFollowUpDirectToolTest`).
- 이 기능 `flow.md` 신규: 끝내기 도구의 실행 나누기, 카드 사건, 끝냄과 그대로 둠, 완료 열 확인의 Mermaid 그림과 단계.
- 이 기능 `README.md` 상태 `구현됨` 과 설명 문장, `node scripts/docs/move-features.ts` 로 영역 목록 갱신.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.quality.application.EvalBundlesTest'
node --test test/repo/quality-bundles.test.ts test/repo/doc-files.test.ts test/repo/doc-code-references.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/quality/bundles/follow-up-confirm-card.json` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 |
| `docs/features/agent/service-concepts/design.md` | 수정 |
| `docs/features/agent/service-concepts/flow.md` | 수정 |
| `docs/features/proactive/attention/flow.md` | 수정 |
| `docs/features/platform/mcp/flow.md` | 수정 |
| `docs/features/connectors/connector-policy/flow.md` | 수정 |
| `docs/features/proactive/follow-up-confirm-card/README.md` | 수정 |
| `docs/features/proactive/follow-up-confirm-card/flow.md` | 신규 |
| `docs/features/README.md` | 수정 |
| `docs/features/proactive/README.md` | 수정 |
