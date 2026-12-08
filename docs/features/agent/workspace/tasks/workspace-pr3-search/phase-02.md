# Phase 02. 이름표, 품질 묶음, 문서

**Execution profile**: standard

## 목표

새 도구가 작업 과정에 한국어 이름으로 보이고, 배포 뒤 품질 묶음으로 확인되고, 문서가 도구를 안다.

**범위 외**: 도구 동작.

## 컨텍스트

**요구사항**: REQ19

**근거 문서**: `docs/features/agent/workspace/design.md`, `docs/features/admin/agent-quality/design.md` 의 "묶음 파일"

## 의도 메모

- 이름표는 `test/repo/tool-label-coverage.test.ts` 가 모든 MCP 도구에 요구한다. web 의 작은 연결이다

## 작업 항목

### 1. `web/packages/shared/src/lib/tool-label.ts`, `tool-kind.ts`

`file_space_search` 의 진행과 끝 문구, `artifact` 종류에 추가.

### 2. 이름표 테스트

`web/test/unit/tool-label.test.ts` 에 접두사가 붙은 `file_space_search` 의 진행과 끝 문구를, `web/test/unit/tool-kind.test.ts` 목록에 이름을 더한다.

### 3. `backend/core/src/main/resources/quality/bundles/workspace.json`

넣기 도구로 txt 를 넣고 새 대화(`newConversation`)에서 찾아 `linkPrefixes` `/files?item=` 를 보는 문항과, 겹치지 않는 낱말로 찾아 `noLinkPrefixes` 와 `includes` 로 없다고 답했는지 보는 문항.

### 4. 문서

`docs/features/platform/mcp/flow.md` 의 요청자 목록, 도구 표, 기능별 경로 표, 살펴보기 목록. `docs/features/agent/workspace/README.md` 와 `flow.md` 의 PR3 진행. `docs/adr/ADR-20261119-file-space-put.md` 에 찾기 도구의 개정 줄. 이 계획 폴더는 PR 에서 지운다.

## 검증

```bash
node --test test/repo/tool-label-coverage.test.ts
cd web && pnpm test:node
cd backend && ./gradlew test --tests '*EvalBundlesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/packages/shared/src/lib/tool-label.ts` | 수정 |
| `web/packages/shared/src/lib/tool-kind.ts` | 수정 |
| `web/test/unit/tool-label.test.ts` | 수정 |
| `web/test/unit/tool-kind.test.ts` | 수정 |
| `backend/core/src/main/resources/quality/bundles/workspace.json` | 신규 |
| `docs/features/platform/mcp/flow.md` | 수정 |
| `docs/features/agent/workspace/README.md` | 수정 |
| `docs/features/agent/workspace/flow.md` | 수정 |
| `docs/adr/ADR-20261119-file-space-put.md` | 수정 |
