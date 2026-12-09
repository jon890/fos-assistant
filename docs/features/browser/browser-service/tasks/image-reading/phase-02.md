# Phase 02. 창 순서와 내부 탭 동작

**Execution profile**: standard

## 목표

창 순서와 내부 탭 동작을 구현하고 독립적으로 검증한다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ14

**근거 문서**: `docs/features/browser/browser-service/spec.md`, `docs/features/browser/browser-service/design.md`의 2단계 읽는 동작과 이미지 빌드 절.

## 의도 메모

**범위 외**: 운영 배포와 Control Plane 호출 전환은 후속 PR이 맡는다.

## 작업 항목

### 1. `browser-image/tests/windows.test.ts`의 시나리오를 먼저 작성한다

"새 창과 부모 관계를 복원하고 지킬 창과 임시 창을 정리 대상에서 뺀다". 가짜 연결로 정상과 거절을 재현한다. 실제 Chromium이 필요한 검사는 이미지 검사에 둔다.

### 2. 창 순서와 내부 탭 동작

창이 뜬 순서와 부모를 추적한다. pluginTabs의 {id,active,guarded}를 매번 반영한다. 재연결 뒤 CDP 목록과 부모 관계에서 순서를 복원하고 사건과 살아 있는 목록이 다르면 목록과 맞춘다. 조회와 읽기는 선택한 창을 고정하고 생성, 종료, 활성화하지 않는다. BrowserCurrentScreen의 종료, 초과 정리 규칙을 이식한다.

### 3. 통합과 회귀 검사

아래 내부 동작 표에 따라 서명 검증 뒤 본문을 받아 분기하고 ready와 responses.json의 실제 성공, 실패 견본을 함께 맞춘다. recover는 여전히 죽은 창만 복구한다. 임시 창 생성에 앞서 Chromium 수명의 컨테이너 전용 임시 디렉터리에 종류, 난수 표지를 원자적으로 적고 그 표지가 있는 빈 문서로 만든다. ID를 기록한 뒤 탐색을 허용한다. 초기 생성 중 종료되면 표지와 목록으로 다시 맞춘다. screen 호출자의 screen.tabs는 동작 기록을 남기지 않고 재연결을 기다리지 않으며 요청 마감 안에 끝난다. 일반 목록 조회와 등록은 직렬화하고 로그인 확인 탭은 호출자가 닫는다.

| 동작 | 요청 → 성공 result | 닿지 못하면 재전송 |
| --- | --- | --- |
| screen.tabs | pluginTabs → currentTabId 또는 null, tabs[{id,url}] | 한 번. 부른 쪽이 screen 이면 다시 보내지 않는다 |
| screen.read | blockedSites, ownedSites, pluginTabs, excludedTabIds, busyRootTabIds → tabId, openerTabIds, beforeUrl, documentUrl, afterUrl, page | 한 번 |
| screen.screenshot | 읽기와 같은 요청 → 같은 식별자, 주소 및 mimeType, imageBase64 | 한 번 |
| document.read | url, blockedSites, ownedSites → beforeUrl, afterUrl, status, 해당 시 location, htmlBase64, contentType | 한 번 |
| screen.trim | pluginTabs, maxAttached, guardedTabIds, finishing, onlyOverflow → {} | 없음 |
| screen.ensure | pluginTabs → tabId, url. 창이 없으면 빈 창 생성 | 없음 |
| screen.recover | tabId → {} | 없음 |
| screen.temporary.open | {} → tabId | 없음 |

실패 견본은 403 blocked_site와 owned_site(connectorId), 409 tab_in_use, page_changed, tab_crashed(tabId), secret_visible, 502 page_unreachable, 413 too_large, 기존 chromium_unreachable, timeout, internal 및 인증 실패 상태를 대조한다.

## 검증

```bash
node --test browser-image/tests/windows.test.ts
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `browser-image/service/windows.ts` | 신규 |
| `browser-image/service/operations.ts` | 수정 |
| `browser-image/service/protocol.ts` | 수정 |
| `browser-image/tests/fixtures/service/responses.json` | 수정 |
| `browser-image/tests/service.test.ts` | 수정 |
| `browser-image/service/server.ts` | 수정 |
| `browser-image/tests/windows.test.ts` | 신규 |
