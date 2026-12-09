# Phase 03. 화면 읽기와 사진

**Execution profile**: standard

## 목표

화면 읽기와 사진을 구현하고 독립적으로 검증한다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ4, REQ14

**근거 문서**: `docs/features/browser/browser-service/spec.md`, `docs/features/browser/browser-service/design.md`의 2단계 읽는 동작과 이미지 빌드 절.

## 의도 메모

**범위 외**: 운영 배포와 Control Plane 호출 전환은 후속 PR이 맡는다.

## 작업 항목

### 1. `browser-image/tests/reading.test.ts`의 시나리오를 먼저 작성한다

"지킬 창과 차단 사이트의 내용을 반환하지 않고 문서가 바뀌면 읽기와 사진을 버린다". 가짜 연결로 정상과 거절을 재현한다. 실제 Chromium이 필요한 검사는 이미지 검사에 둔다.

### 2. 화면 읽기와 사진

서비스의 page는 격리 실행 공간에서 얻은 식의 원값이다. backend/core/src/main/resources/browser/page-read.js의 __COMMAND__ 분기(누르기, 초점 옮기기)까지 TypeScript 원본으로 옮기되 screen.read는 명령 null로만 실행한다. Java PageReadScript와 같은 financial-domains.json 및 상한 치환을 비교 기준으로 사용한다. parse의 글자 자르기, 상한, 막힌 링크의 사람 몫 표시와 shotUnsafe는 다음 Control Plane PR이 맡는다. 상수와 금융 도메인은 이미지 안 read-values.ts와 financial-domains.json에 둔다. 늘 도는 test/repo/browser-read-values.test.ts가 Java 상수 일곱 개와 금융 도메인 원본을 대조한다. design.md의 내부 계약과 다음 PR 설명에 원값, 명령 분기와 생성물의 소유권을 명시한다.

### 3. 통합과 회귀 검사

제외한 탭과 busyRootTabIds의 중계, 로그인 자손을 기존 BrowserAgentTabs와 BrowserTabControl의 각 탐색 상한 및 시작점대로 거절한다. 그 뒤 공개 주소와 그룹 차단을 먼저 보고 ownedSites에서 최초 일치한 connectorId를 반환한다. sites.ts의 호스트 정규화와 일치 함수는 BlockedSites.host의 사용자 정보, 포트 제거, 말단 점, 대소문자, IPv6 처리, 점 경계 하위 호스트 일치를 따른다. tests/fixtures/service/sites.json에 기존 Java 판정과 도구 기록 호스트 견본을 두고 이미지 테스트와 뒤 Control Plane 테스트가 같은 파일을 쓴다. 읽기 전후의 문서 식별자와 주소, 사진에 담길 프레임과 비밀 칸, 비밀번호 가림을 기존 판정대로 확인한다. 예외 원문과 콘텐츠는 기록하지 않고 정규화한 사이트만 남긴다.

## 검증

```bash
node --test browser-image/tests/reading.test.ts
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `browser-image/service/read-values.ts` | 신규 |
| `browser-image/service/financial-domains.json` | 신규 |
| `test/repo/browser-read-values.test.ts` | 신규 |
| `browser-image/Dockerfile` | 수정 |
| `browser-image/service/page-read.ts` | 신규 |
| `browser-image/service/sites.ts` | 신규 |
| `browser-image/service/screenshot.ts` | 신규 |
| `browser-image/service/action-log.ts` | 수정 |
| `browser-image/tests/fixtures/service/sites.json` | 신규 |
| `browser-image/service/protocol.ts` | 수정 |
| `browser-image/tests/fixtures/service/responses.json` | 수정 |
| `browser-image/tests/service.test.ts` | 수정 |
| `browser-image/service/server.ts` | 수정 |
| `docs/features/browser/browser-service/design.md` | 수정 |
| `browser-image/tests/reading.test.ts` | 신규 |
