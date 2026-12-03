# Phase 03. 도구 화면 문구와 문서

**Execution profile**: standard

## 목표

도구 화면에서 셸 계열 확인 창과 "안전하게 분리되지 않은 에이전트" 문장을 지우고, `MEMBER` 에게 관리자 등급 항목의 이유 한 줄을 보인다. 바뀐 규칙을 기능 문서와 ADR 에 맞춘다.

**범위 외**: 백엔드 등급과 만들기 경로는 phase 01, 기존 에이전트 켜기는 phase 02 다. 그룹 공개 화면 문구는 PR2 다.

## 컨텍스트

**요구사항**: REQ2, REQ3

**근거 문서**: `docs/features/agent/open-agent-tools/spec.md`, `docs/features/agent/open-agent-tools/design.md` 의 "PR1 주인 등급과 기본 켜기" 의 화면 줄과 "다른 기능의 규칙 변경"

- 화면: `web/src/components/agent/agent-tools-section.tsx`, `web/src/components/agent/agent-connections-section.tsx`, `web/src/lib/agent-connection.ts`.
- 서버는 이미 관리자 등급 항목을 `MEMBER` 에게도 `editable: false` 로 돌려준다.

## 의도 메모

- 확인 창은 관리자 등급을 켤 때만 남는다. 셸 계열 문구 분기와 연결 위험 안내(`hasConnections`)는 쓸 곳이 없어 지운다.
- 화면 문구는 해요체로 "다른 사람의 데이터에 닿아 관리자만 켤 수 있어요" 로 쓴다.

## 작업 항목

### 1. 화면

- `agent-tools-section.tsx`: 확인 창 설명에서 셸 계열과 그림, 영상 분기를 지우고 `hasConnections` 를 뺀다. 관리자 등급 항목의 이유 줄을 바꾼다.
- `agent-connection.ts`, `agent-connections-section.tsx`: 위험 문구에서 "안전하게 분리되지 않은 에이전트" 문장을 지운다.
- 브라우저 테스트 `agent-tools.spec.ts`, `agent-connections.spec.ts` 의 문구와 확인 창 기대를 맞춘다.

### 2. 문서

- `docs/features/agent/agent-skill/README.md` 의 "에이전트 도구", `docs/features/agent/agent-tools/README.md`.
- `docs/code-architecture.md` 의 "경계 없음" 3.
- ADR-20261203 / open-tool-tiers 와 그것이 개정하는 ADR 의 "아직 구현하지 않았다" 를 PR1 범위만큼 고친다.
- 기능 README 의 상태 줄과 지금 동작.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm format:check && pnpm test:node
cd web && orch slot heavy -- pnpm test:browser agent-tools agent-connections
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/agent/agent-tools-section.tsx` | 수정 |
| `web/src/components/agent/agent-detail-body.tsx` | 수정 |
| `web/src/components/agent/agent-connections-section.tsx` | 수정 |
| `web/src/lib/agent-connection.ts` | 수정 |
| `web/test/browser/agent-tools.spec.ts` | 수정 |
| `web/test/browser/agent-connections.spec.ts` | 수정 |
| `docs/features/agent/agent-skill/README.md` | 수정 |
| `docs/features/agent/agent-tools/README.md` | 수정 |
| `docs/features/agent/open-agent-tools/README.md` | 수정 |
| `docs/code-architecture.md` | 수정 |
| `docs/adr/ADR-20261203-open-tool-tiers.md` | 수정 |
