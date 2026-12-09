# Phase 06. 도구 안내와 품질 묶음

**Execution profile**: standard

## 목표

모델과 웹이 새 도구 이름을 사용하도록 안내한다. 기존 실행 기록의 이름표는 유지하고 기존 작업 지식의 편집 이력을 보존한다.

**범위 외**: 원격 화면 UI와 플러그인의 서비스 이전은 다음 PR에서 맡는다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ5, REQ9

**근거 문서**: `docs/features/browser/browser-single-screen/design.md`

## 작업 항목

### 1. 현재 화면 동작 변경

모델과 웹이 새 도구 이름을 사용하도록 안내한다. 기존 실행 기록의 이름표는 유지하고 기존 작업 지식의 편집 이력을 보존한다. 설계 검증 표의 해당 사례를 테스트에 먼저 작성한다.

### 2. `backend/app/src/test/java/com/bifos/assistant/context/ServiceConceptsInstructionsTest.java` 검증

품질 묶음에서 탭 정리, 사이트 셋을 차례로 보기, 지도에서 강남역 열기를 확인한다. list-browser-tabs를 포함한 기존 묶음을 고친다. WithheldToolContent는 옛 실행 이름을 유지한다. 적용한 seed와 cleanup은 그대로 두고 새 시각 폴더와 Java 데이터 마이그레이션을 써서 작업 지식의 편집 이력을 보존한다. 웹 이름표와 상태 줄과 플러그인 안내에서 옛 도구를 찾는다.

## 검증

```bash
cd backend
orch slot heavy -- ./gradlew :app:test --tests "*ServiceConceptsInstructionsTest"
orch slot heavy -- ./gradlew :core:test --tests "*BrowserGuideJudgeTest"
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/app/src/test/java/com/bifos/assistant/context/ServiceConceptsInstructionsTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/ServiceConceptsInstructions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/browserguide/domain/BrowserGuideJudge.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/browserguide/BrowserGuideJudgeTest.java` | 수정 |
| `backend/core/src/main/resources/quality/bundles/browser-single-screen.json` | 신규 |
| `backend/core/src/main/resources/quality/bundles/agent-browser.json` | 수정 |
| `backend/core/src/main/resources/quality/bundles/browser-lock.json` | 수정 |
| `backend/core/src/main/resources/quality/bundles/browser-playbook.json` | 수정 |
| `backend/core/src/main/resources/quality/bundles/open-agent-tools.json` | 수정 |
| `backend/core/src/main/resources/quality/bundles/chat-service-connection.json` | 수정 |
| `web/packages/shared/src/lib/tool-label.ts` | 수정 |
| `web/packages/shared/src/lib/tool-kind.ts` | 수정 |
| `web/src/lib/status-line.ts` | 수정 |
| `backend/core/src/main/java/db/migration/V20261206142806__browser_single_screen_playbooks.java` | 신규 |
| `backend/core/src/main/resources/playbooks/browser-single-screen-20261206142806/PLAYBOOK.md` | 신규 |
| `web/test/unit/tool-label.test.ts` | 수정 |
| `web/test/node/status-line.test.ts` | 수정 |
