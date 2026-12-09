# Phase 03. 품질 묶음 문항과 기능 문서

**Execution profile**: standard

## 목표

비서가 로그인 알림에 안내 글을 쓰는지 품질 묶음 `in-chat-login` 이 배포 뒤 본다. 기능 문서의 상태를 맞춘다.

**범위 외**: 웹(4번).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/browser/handoff-screen/design.md` 의 "검증 전략" REQ7, `docs/features/admin/agent-quality/design.md` 의 "묶음 파일"

- 묶음: `backend/core/src/main/resources/quality/bundles/in-chat-login.json`
- 판정: `backend/core/src/main/java/com/bifos/assistant/quality/` 의 `EvalBundle`, `EvalJudge`, `EvalRunner`

## 의도 메모

- 지금 판정 칸은 도구 인자와 넘기기 줄을 보지 못한다. 코디네이터 답(2026-12-10): 선택 판정 칸 `handoffGuide` 를 더한다. 없으면 지금 판정과 같고, 글 내용은 맞추지 않고 비어 있지 않은지만 본다. 별도 커밋, 단위 테스트. `docs/features/admin/agent-quality/design.md` 에 칸 한 줄.

## 작업 항목

### 1. `in-chat-login.json` 에 문항 하나

### 2. 판정 칸 `handoffGuide` 와 그 단위 테스트, 묶음 파일 설계 문서

### 3. `docs/features/browser/handoff-screen/README.md` 의 진행 줄

### 4. 이 phase 를 검증하는 `EvalJudgeTest`, `EvalBundlesTest`

칸이 참이고 비서 글이 있는 로그인 넘기기가 있으면 통과, 없으면 실패. 칸이 없으면 지금 판정과 같다. 새 문항이 묶음 검사를 통과한다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*EvalBundles*' --tests '*EvalJudge*'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/quality/bundles/in-chat-login.json` | 수정 |
| `docs/features/browser/handoff-screen/README.md` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/domain/EvalBundle.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalJudge.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/dto/EvalObservation.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalJudgeTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 |
| `docs/features/admin/agent-quality/design.md` | 수정(칸 한 줄) |
