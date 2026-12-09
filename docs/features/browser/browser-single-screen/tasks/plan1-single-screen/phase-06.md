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

정상 경로와 설계 검증 표의 실패 사례를 추가한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests "*ServiceConceptsInstructionsTest"
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/app/src/test/java/com/bifos/assistant/context/ServiceConceptsInstructionsTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/ServiceConceptsInstructions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/browserguide/domain/BrowserGuideJudge.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/browserguide/BrowserGuideJudgeTest.java` | 수정 |
