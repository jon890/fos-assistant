# Phase 04. 대화 화면 브라우저 테스트와 스크린샷, 문서

**Execution profile**: standard

## 목표

REQ9, REQ10, REQ11 의 인수 조건을 360px 와 넓은 화면, 라이트와 다크에서 브라우저 테스트로 확인하고 `warm-chat-*.png` 사진을 남긴다. 화면 구조 문서를 새 모양에 맞춘다.

**범위 외**: 픽셀 비교 기준 이미지(설계 "스크린샷 기준").

## 컨텍스트

**요구사항**: REQ9, REQ10, REQ11

**근거 문서**: `docs/features/chat/warm-companion/design.md` 의 "검증 전략" 과 "PR 나눔" PR4 행

- 같은 모양의 테스트는 `web/test/browser/result-card.spec.ts` 다(`readDrawnPair`, `contrast`, 두 밝기 전환, `testInfo.outputPath` 사진).
- 답 글은 가짜 Hermes 의 `/__test/script` 로 정한다(`web/test/browser/activity-progress.spec.ts` 의 `script`). 도는 동안은 `SCRIPT_PAUSE_EVENT` 와 `hermes.releaseLongActivity()` 로 붙잡는다.
- Playwright 프로젝트는 `mobile`(390px)과 `desktop`(1280px)이다. 휴대폰 단언은 360px 로 맞춘 뒤 본다.

## 작업 항목

### 1. `web/test/browser/warm-chat-screen.spec.ts` 신규

- 말풍선: 문단, 표, 문단인 답을 받아 사람 말풍선의 바탕이 `--primary`, 오른쪽 끝 정렬, 답 말풍선 둘의 바탕이 `--card`, 왼쪽 정렬이고 표가 말풍선 밖이다. 사람 말풍선 글과 답 말풍선 글의 대비가 두 밝기에서 4.5:1 이상이다.
- 결과 카드: `RESULT_RECEIPT_PROBE` 답의 결과 카드가 말풍선 밖이고 결론 문장은 말풍선 안이다.
- 작업 과정: 도는 동안 알약의 바탕이 `--pill`, 모서리가 원이고, 지금 하는 일과 걸린 시간 글의 대비가 두 밝기에서 4.5:1 이상이다. 누르면 펼쳐지고, 끝나면 `data-pill` 이 없는 접힌 상자 줄이다.
- 위 막대(휴대폰): 기본 대화에 얼굴과 앱 이름이 보이고, 사용 사례 화면 위 막대에는 얼굴이 없다. 기본 비서 답에 이름표(`answer-agent-name`)가 없다. 넓은 화면에는 얼굴이 보이지 않는다.
- 탭 바(휴대폰): 골라진 탭에만 알약 바탕(`--primary-soft`)이 있고 탭 높이가 44px 이상이다. 입력창 모서리가 28px 이고 그림자가 있다. 넓은 화면은 옆 막대의 골라진 곳에 같은 알약 바탕이 있다.
- 사진: 각 사례에서 360px 와 1280px, 라이트와 다크로 `warm-chat-<이름>-<폭>-<밝기>.png` 를 남긴다.

### 2. 상태 줄과 보관함의 얼굴

- `web/test/browser/browser-card.spec.ts` 의 상태 줄 사례에 얼굴이 숨는 단언을, `web/test/browser/shell.spec.ts` 의 보관함 대화 사례에 얼굴이 없는 단언을 더한다.

### 3. 문서

- `web/docs/code-architecture.md`: "화면 틀" 그림과 위 막대 문단(기본 대화는 얼굴과 앱 이름), 대화 화면 구조 표(내가 보낸 줄, 비서가 답한 줄, 입력창, 작업 과정), "비서 얼굴" 문장.
- `docs/features/chat/single-chat-ui/README.md` 의 "위 막대 한 줄" 에 얼굴을 더한다.
- `docs/features/chat/warm-companion/README.md`: PR4 문단을 지금 동작으로 쓰고 `covers` 에 PR4 파일을 더하며, 상태 줄을 바꾸고 `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.
- 구현이 설계와 달라진 곳(사람 말풍선 상자 파일, 기본 대화의 제목)을 `design.md` 에 고친다.
- 이 계획 폴더를 지운다.

## 검증

```bash
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser test/browser/warm-chat-screen.spec.ts test/browser/browser-card.spec.ts test/browser/shell.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/test/browser/warm-chat-screen.spec.ts` | 신규 |
| `web/test/browser/browser-card.spec.ts` | 수정 |
| `web/test/browser/shell.spec.ts` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
| `docs/features/chat/single-chat-ui/README.md` | 수정 |
| `docs/features/chat/warm-companion/README.md` | 수정 |
| `docs/features/chat/warm-companion/design.md` | 수정 |
