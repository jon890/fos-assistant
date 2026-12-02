# Phase 05. "외부 서비스 연결" 화면에 버전과 바뀐 점을 그린다

**Execution profile**: standard

## 목표

목록 카드의 "자세히" 와 플러그인 연결 화면의 이름 아래에 "버전 0.2.0" 을, 연결 화면에 "바뀐 점" 절을 그린다.

**범위 외**: 값의 검사 규칙(phase 1, 4).

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ6, REQ7

**근거 문서**: `docs/features/connectors/plugin-version/spec.md` 의 REQ4부터 REQ7까지, DECISION15, DECISION19, `docs/features/connectors/plugin-version/design.md` 의 "웹"

- `web/src/lib/connection-route.ts` 의 `safeSummary` 가 응답 칸을 타입 확인하며 복사한다. 틀린 장식 칸은 throw 하지 않고 null 로 둔다(throw 하면 목록 전체가 실패한다).
- `web/src/lib/connection.ts` 의 `ConnectorSummary` 타입, `connectorAppearanceLinkHref`.
- `web/src/components/connector/connector-catalog.tsx` 의 `hasCardContent` 와 "자세히" 조건(`(available && tools) || link || readmeUrl`).
- `web/src/components/connector/connector-identity.tsx` 의 `ConnectorHeading`, `ConnectorLink`(새 탭, `rel="noopener noreferrer"`, sr-only 제목).
- 연결 화면은 `web/src/app/connections/[id]/page.tsx` 가 아니라 그 안의 `web/src/components/connector/connector-connection-panel.tsx` 가 그린다. 절 배치는 `ConnectorToolsSection` 처럼 `<section className="space-y-2"><h2 className="text-sm font-semibold">` 꼴이고 `ConnectorLimitSections` 다음, 연결 해제 단추 앞에 둔다.
- 날짜는 `web/src/lib/connection-load.ts` 의 `formatChecked` 처럼 `Intl.DateTimeFormat("ko-KR", { dateStyle: "medium" })` 꼴을 날짜만으로 쓴다(`2026. 12. 2.`). 시간대 이동이 없게 UTC 로 만든다.
- 파일 길이: `web/src` 는 400줄 상한이고 `connection-route.ts`(392줄), `connection.ts`(385줄)는 여유가 없다. `connector-connection-panel.tsx` 는 기준값 429줄을 넘지 못한다(`scripts/checks/file-length-baseline.json`). 그래서 확인과 복사, 날짜 표기는 새 `web/src/lib/connection-release.ts` 에 두고, 패널에는 import 한 줄과 컴포넌트 한 줄만 더한다(늘어나는 줄이 기준값 안이면 그대로, 넘으면 `ConnectorLimitSections` 옆 기존 줄을 합치지 않고 바뀐 점 절을 `ConnectorHeading` 이 있는 `connector-identity.tsx` 쪽 묶음으로 옮긴다).
- rule-69: 응답이 와서 줄이 생겨도 입력 칸을 다시 만들지 않는다. 새 줄과 절은 입력 폼 밖에 둔다.

## 작업 항목

### 1. `web/src/lib/connection-release.ts` 와 `web/src/lib/connection.ts`

새 모듈에 `ConnectorChange = { version: string; date: string; items: string[] }`, `safeRelease(item)`(아래 2 의 확인과 복사), `formatChangeDate(date: string): string` 을 둔다. `connection.ts` 의 `ConnectorSummary` 에는 `version?: string | null`, `changes?: ConnectorChange[] | null`, `changelogUrl?: string | null` 세 줄만 더한다.

### 2. `web/src/lib/connection-route.ts` 의 `safeSummary`

`...safeRelease(item)` 한 줄로 펼친다. `version`: 문자열이면 그대로, 아니면 null. `changes`: 배열 1\~3개이고 항목이 위 모양(`items` 문자열 1\~10개)이면 그 칸만 복사, 아니면 null. `changelogUrl`: `connectorAppearanceLinkHref`.

### 3. 화면

- `connector-catalog.tsx`: "자세히" 안 맨 위에 `data-testid="connector-version"` 의 "버전 0.2.0" 줄. `hasCardContent` 와 "자세히" 조건이 버전도 본다. 운영 목록에서 빠진 카드(`available` 거짓)는 Control Plane 이 버전을 비워 보내므로 따로 막지 않는다.
- `connector-identity.tsx` 의 `ConnectorHeading`: 설명 아래, 접힘 밖에 `data-testid="connector-version"` 의 "버전 0.2.0".
- 새 `web/src/components/connector/connector-changes.tsx` 의 `ConnectorChanges({ changes, changelogUrl, title })`: `data-testid="connector-changes"` 절, 제목 "바뀐 점", 항목마다 "0.2.0 , 2026. 12. 2." 머리와 `<ul>` 의 `<li>` 글자 노드. 기록 주소가 있으면 절 아래 `ConnectorLink`(label "전체 기록", `data-testid="connector-changelog-link"`). 바뀐 점이 없으면 아무것도 그리지 않는다. `ConnectorLink` 에 `testId` 를 받게 넓힌다.
- `connector-connection-panel.tsx`: `ConnectorLimitSections` 다음에 `<ConnectorChanges ... />`.

### 4. 테스트

- `web/test/node/connector-catalog-route.test.ts`: 세 칸이 복사되고, 4개 이상 changes, 문자열 아닌 version, 11줄 items, http 기록 주소는 그 칸만 null 이고 플러그인은 남는다. 칸이 없는 옛 응답은 null.
- `web/test/unit/connector-card.test.ts`: `formatChangeDate("2026-12-02")` 가 `2026. 12. 2.`.
- `web/test/browser/connector-card.spec.ts`: 버전 있는 카드의 "자세히" 안 "버전 0.2.0", 도구와 링크가 없는 카드에 버전만으로 "자세히" 생김, 버전 없는 카드에 버전 줄 없음. 연결 화면에서 펼치지 않은 이름 아래 버전, "바뀐 점" 의 3개 항목 순서와 `**굵게**` 가 글자 그대로, "전체 기록" 링크의 `target`, `rel`, 버전 없거나 changes 없으면 절 없음.

### 5. 기능 문서

- `docs/features/connectors/plugin-version/README.md`: `상태: 구현됨`, 지금 동작(카드, 연결 화면, 비는 경우, 버전 올림 검사 자리).
- `docs/features/connectors/connector/README.md`: 화면 설명에 이 기능을 가리키는 한 줄.
- `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

## 검증

```bash
cd web && node --test test/node/connector-catalog-route.test.ts test/unit/connector-card.test.ts
cd web && pnpm exec tsc --noEmit -p .
cd web && pnpm test:browser test/browser/connector-card.spec.ts
node --test test/repo/connector-neutral.test.ts test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/connection.ts` | 수정 |
| `web/src/lib/connection-release.ts` | 신규 |
| `web/src/lib/connection-route.ts` | 수정 |
| `web/src/components/connector/connector-catalog.tsx` | 수정 |
| `web/src/components/connector/connector-identity.tsx` | 수정 |
| `web/src/components/connector/connector-changes.tsx` | 신규 |
| `web/src/components/connector/connector-connection-panel.tsx` | 수정 |
| `web/test/node/connector-catalog-route.test.ts` | 수정 |
| `web/test/node/agent-connection-route.test.ts` | 수정 (route 모듈의 새 의존 주입) |
| `web/test/node/connector-oauth-route.test.ts` | 수정 (route 모듈의 새 의존 주입) |
| `test/repo/doc-files.test.ts` | 수정 (플러그인 root 의 CHANGELOG.md 를 문서 자리 예외로) |
| `web/test/unit/connector-card.test.ts` | 수정 |
| `web/test/browser/connector-card.spec.ts` | 수정 |
| `docs/features/connectors/plugin-version/README.md` | 수정 |
| `docs/features/connectors/connector/README.md` | 수정 |
| `docs/features/connectors/README.md` | 수정 |
