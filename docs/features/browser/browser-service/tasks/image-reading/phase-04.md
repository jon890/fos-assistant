# Phase 04. 문서 첫 응답과 임시 탭 정리

**Execution profile**: standard

## 목표

문서 첫 응답과 임시 탭 정리를 구현하고 독립적으로 검증한다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ14

**근거 문서**: `docs/features/browser/browser-service/spec.md`, `docs/features/browser/browser-service/design.md`의 2단계 읽는 동작과 이미지 빌드 절.

## 의도 메모

**범위 외**: 운영 배포와 Control Plane 호출 전환은 후속 PR이 맡는다.

## 작업 항목

### 1. `browser-image/tests/document.test.ts`의 시나리오를 먼저 작성한다

"첫 최상위 GET만 진행하고 응답이 크거나 마감돼도 임시 창을 닫는다". 가짜 연결로 정상과 거절을 재현한다. 실제 Chromium이 필요한 검사는 이미지 검사에 둔다.

### 2. 문서 첫 응답과 임시 탭 정리

BrowserDocumentResponse와 같이 서비스 워커를 우회하고 스크립트를 끈 다음 CDP Fetch에서 요청과 응답을 멈춘다. 최상위 프레임, 문서 종류, GET, 검사한 URL이 맞을 때만 진행하고 응답의 요청 ID까지 대조한다. 리다이렉트는 location만 전달하고 후속 탐색을 허용하지 않는다. 200 HTML만 기존 상한 안에서 스트림으로 읽는다.

### 3. 통합과 회귀 검사

정상, 실패, 마감에 스트림과 임시 문서 창을 정리한다. 서비스 재시작 뒤 남은 문서 창은 새 요청 전에 정리하고 로그인용 창과 일반 사용자 창은 보존한다. 문서용 임시 창이 원격 화면 목록에 나타나는 경합도 테스트한다.

## 검증

```bash
node --test browser-image/tests/document.test.ts
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `browser-image/service/document.ts` | 신규 |
| `browser-image/service/windows.ts` | 수정 |
| `browser-image/service/protocol.ts` | 수정 |
| `browser-image/tests/fixtures/service/responses.json` | 수정 |
| `browser-image/tests/service.test.ts` | 수정 |
| `browser-image/service/server.ts` | 수정 |
| `browser-image/tests/document.test.ts` | 신규 |
