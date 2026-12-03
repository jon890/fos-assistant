# Phase 01. 기억 화면에서 개인 지식 열기와 검토

**Execution profile**: standard

## 목표

사용자가 지식 문서를 오가고 보관하고 살펴보기에서 낸 제안을 검토한다.

**범위 외**: 처음 채우기와 살펴보기 입력과 결과의 지식 연결.

## 컨텍스트

서버의 `MemoryService` 문서 조회와 수정은 요청자와 문서의 버전을 대조한다. `McpController` 는 살펴보기 중 쓸 수 있는 도구를 고른다.

**요구사항**: REQ1, REQ3, REQ4, REQ6

**근거 문서**: `docs/features/proactive/personal-knowledge/spec.md`, `docs/features/proactive/personal-knowledge/design.md`

## 의도 메모

- 기존 기억 목록에 개인 지식 제안만 추가하고 검토 동작을 재사용한다. 대상이 사라진 제안은 그대로 검토할 수 있게 표시한다.
- 문서는 React 평문으로 그리며 개인 지식 목록에서 풀린 링크만 연다.

## 작업 항목

### 1. 잠금과 판 대조를 재사용해 지식 문서 보관과 되살리기 API를 만들고 제안의 대상 번호를 응답에 추가한다.
### 2. 기억 탭의 검토 절과 문서 탭을 연결한다. 문서 링크와 주소로 열고 보관한 목록을 따로 보인다.
### 3. 관리자 개인 지식 행을 켜진 상태로 잠근다. 살펴보기 트리에서 지식 도구를 받고 제안만 남긴다.
### 4. 문서 API와 데스크톱과 모바일 화면 검사를 추가한다. 기능 README를 맞춘다.

## 검증

```bash
cd backend && ./gradlew test --tests '*MemoryDocumentTest' --tests '*MemoryDocumentControllerTest' --tests '*Mcp*Test'
cd web && pnpm test:browser memory-document.spec.ts memory.spec.ts agent-memory.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/memory/**` | 신규/수정 (문서 상태와 제안) |
| `backend/src/main/java/com/bifos/assistant/mcp/**` | 신규/수정 (살펴보기의 제안 도구) |
| `backend/src/main/resources/quality/bundles/personal-knowledge.json` | 수정 (대화에서 제안 남기기 확인) |
| `backend/src/test/**` | 신규/수정 (API와 MCP 검사) |
| `web/src/**` | 신규/수정 (기억과 관리자 화면 및 중계) |
| `web/test/browser/**` | 신규/수정 (데스크톱과 모바일 검사) |
| `docs/features/**` | 신규/수정 (바뀐 동작) |

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 지식 문서 두 개와 링크 | 링크를 누르고 없는 key를 확인한다 | 대상이 열리고 없는 key는 안내가 보인다 | 로컬 브라우저 | 코디네이터 | push 한 구현 브랜치 | PR 전 |
| REQ3 | 살펴보기 실행 | 지식 도구를 호출하고 검토한다 | 제안으로 남고 대상 제목과 수락과 거절이 보인다 | 로컬 MCP와 브라우저 | 코디네이터 | push 한 구현 브랜치 | PR 전 |
| REQ4 | 관리자 로그인 | 에이전트의 기억 설정을 연다 | 개인 지식 행이 켜져 있고 잠겨 있다 | 로컬 브라우저 | 코디네이터 | push 한 구현 브랜치 | PR 전 |
| REQ6 | 지식 문서 | 보관하고 주소로 연 뒤 되살린다. 오래된 판과 다른 사용자 요청을 확인한다 | 보관 표시가 보이고 되살리면 일반 목록에 온다. 잘못된 요청은 실패한다 | 로컬 API와 브라우저 | 코디네이터 | push 한 구현 브랜치 | PR 전 |
