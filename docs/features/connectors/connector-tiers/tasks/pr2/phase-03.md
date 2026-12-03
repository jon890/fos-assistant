# Phase 03. 연결 화면을 안정과 실험 구역으로 나누고 위쪽 탭으로 이동한다

**Execution profile**: standard

## 목표

`/connections` 의 "연결한 서비스", "연결할 수 있는 서비스" 두 묶음을 "안정", "실험" 구역으로 바꾸고, 위쪽 이동 탭이 같은 화면의 구역 제목으로 스크롤한다.

**범위 외**: 필터와 저장한 로그인(대화로 하는 서비스 연결 PR3, 아직 머지 전).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/connectors/connector-tiers/design.md` 의 "PR2 연결 화면"(이 PR2 가 먼저 머지되는 줄)

## 의도 메모

- 탭은 이동 링크다. `role="tablist"` 를 쓰지 않는다(설계 DECISION9). 주소의 질의를 바꾸지 않으려고 `href="#..."` 대신 단추가 `scrollIntoView` 하고 구역 제목(`tabIndex=-1`)에 초점을 준다.
- 구역 안은 연결한 것을 먼저 둔다(설계 DECISION8). 카드는 등급과 상관없이 같다.

## 작업 항목

### 1. `web/src/lib/connection.ts`, `web/src/lib/connection-route.ts`

`ConnectorSummary.tier?: "stable" | "experimental"`. `safeSummary` 가 `item.tier === "stable" ? "stable" : "experimental"`.

### 2. `web/src/components/connector/connector-catalog.tsx`

구역 순서 안정, 실험. 빈 구역과 그 탭은 그리지 않는다. 위쪽에 탭 링크 묶음(`nav`).

### 3. `web/test/node/connector-catalog-route.test.ts`

`safeSummary` 가 `tier` 를 늘 내고, 칸 없음, 모르는 값, 문자열 아님이 `experimental` 이 된다.

### 4. `web/test/browser/connector-card.spec.ts`

두 구역의 순서, 연결 상태와 관계없이 안정 카드가 안정 구역에 들고 구역 안에서 연결한 것이 먼저 옴, 빈 구역과 탭이 빠짐, 탭을 누른 뒤 주소(질의 포함)가 그대로이고 구역 제목에 초점, 실험 구역의 "연결하기", 연결된 실험 카드의 상태 표시와 "연결 확인", 카탈로그에서 빠진 카드("지금은 쓸 수 없어요")가 실험 구역에 보임. 기존 두 묶음 단언을 새 구역으로 바꾼다.

### 5. 문서

`docs/features/connectors/connector/README.md` 의 "외부 서비스 연결 화면" 순서 문장, `docs/features/connectors/connector-tiers/README.md` 를 지금 동작으로.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
cd web && node --test test/node/connector-catalog-route.test.ts
cd web && pnpm test:browser test/browser/connector-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/connection.ts` | 수정 |
| `web/src/lib/connection-route.ts` | 수정 |
| `web/src/components/connector/connector-catalog.tsx` | 수정 |
| `web/test/node/connector-catalog-route.test.ts` | 수정 |
| `web/test/browser/connector-card.spec.ts` | 수정 |
| `docs/features/connectors/connector/README.md` | 수정 |
| `docs/features/connectors/connector-tiers/README.md` | 수정 |
