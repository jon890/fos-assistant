# Phase 06. 브라우저 테스트와 기능 문서

**Execution profile**: standard

## 목표

[이어 하기] 단추의 화면 동작을 좁은 폭과 넓은 폭의 브라우저 테스트로 확인하고, 바뀐 동작을 기능 README 와 관련 설계 문서에 적는다.

**범위 외**: 서버와 화면 코드의 새 동작(앞 phase). 이 phase 에서 화면 결함을 찾으면 같은 phase 에서 고치고 변경 파일 표에 더한다.

## 컨텍스트

**요구사항**: REQ6, REQ7, REQ8

**근거 문서**: `docs/features/proactive/resume-yesterday/spec.md` 의 REQ6~REQ8 인수 조건, 같은 폴더 `design.md` 의 "검증 전략", "다른 기능의 규칙 변경"

- 브라우저 테스트는 `web/test/browser/*.spec.ts` 이고 Control Plane(H2)과 가짜 Hermes 를 함께 띄운다(`web/test/browser/fixtures.ts`). 서버가 남기는 모양의 줄을 이력 응답에 더해 화면만 보는 선례가 `web/test/browser/check-result-message.spec.ts`(`page.route`)다. 결과 카드 선례는 `web/test/browser/result-card.spec.ts`, 승인 카드는 `approval-card.spec.ts`, 대기 줄은 `chat-queue.spec.ts` 다.
- 서버 판정과 동시성, 기록 구역은 phase-03, phase-04 의 backend 테스트가 본다. 이 phase 는 화면이 응답마다 맞게 움직이는지 본다. `/api/briefing/resume` 응답은 `page.route` 로 정하고, `RESUMED` 사례는 그 route 안에서 실제 대기 줄 라우트(`/api/chat/conversations/<id>/pending`)에 그 글을 넣어 받은 줄을 `queue` 로 돌려준다. 그러면 실제 turn 이 돌아 내 말풍선과 가짜 Hermes 의 답이 보인다.

## 의도 메모

- 실제 사람 계정의 멈춘 일이 있어야 해서 품질 묶음 문항으로 만들 수 없다(설계 "검증 전략"). 배포 뒤 코디네이터가 선택 카드와 로그인 카드에서 멈춘 일로 한 번씩 왕복시켜 본다. 그 까닭을 PR 본문에 적는다.

## 작업 항목

### 1. 신규 `web/test/browser/briefing-resume.spec.ts`

이력 응답 끝에 브리핑 답(기본 대화의 저장된 ASSISTANT 메시지, `<result title="아침 브리핑">` 블록에 `resume="r1"` 줄 하나와 보통 줄 하나)을 더한다. 두 폭(`mobile`, `desktop` 프로젝트)에서 돈다.

- `resume` 줄에만 [이어 하기] 단추가 있고 보통 줄에는 없다. 단추 높이가 44px 이상이다.
- `LIVE` 승인: 대화 흐름에 승인 카드가 있는 상태(승인 카드 선례의 준비 방식)에서 누르면 그 승인 카드가 화면 안으로 스크롤되고, 승인 결정 요청(`/api/connector-actions/...`)은 나가지 않는다.
- `LIVE` 다른 대화: "다른 대화에서 기다리는 것" 의 그 대화 줄(`data-testid="elsewhere-conversation"`)로 간다.
- `RESUMED`: 누르면 기본 대화에 그 글이 내 말풍선으로 보이고 비서의 답이 시작된다.
- `ALREADY_RUNNING`, `STOPPED`: 그 줄 아래 "이미 이어 가고 있어요", "그만둔 일이에요" 가 보이고 대기 줄 요청은 나가지 않는다.
- 빠른 두 번 누름: `/api/briefing/resume` 요청이 한 번만 나가고 내 말풍선은 하나다.
- 기본 대화가 아닌 대화의 같은 답에는 단추가 없다.

### 2. 문서

- `docs/features/proactive/resume-yesterday/README.md`: 상태를 "구현됨" 으로 바꾸고 [이어 하기] 의 지금 동작(살아 있는 카드로 가기, 다시 시키기와 대기 말풍선, 이미 풀린 일의 문구, 두 번 누름)을 적는다. 바꾼 뒤 `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.
- 서버 문서(`data-schema.md`, 설계의 포트 자리)는 phase-04 가 고쳤다. 화면 구현이 설계 "화면(PR2)" 과 다른 곳이 있으면 `design.md` 를 함께 고친다.
- `docs/features/chat/warm-companion/design.md` 의 "결과 블록(PR3)" 칸 표에 항목의 `resume` 속성을 더한다.
- `docs/features/chat/chat-flow-only/README.md` 의 "대화 흐름의 카드로 가기" 에 승인 카드 대상(`approval`)을 더한다.
- 이 계획 폴더(`docs/features/proactive/resume-yesterday/tasks/resume-button/`)는 PR 의 마지막 커밋에서 지운다.

## 검증

```bash
cd web && pnpm test:browser briefing-resume.spec.ts
cd web && pnpm test:browser result-card.spec.ts approval-card.spec.ts chat-queue.spec.ts
node --test test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/test/browser/briefing-resume.spec.ts` | 신규 |
| `docs/features/proactive/resume-yesterday/README.md` | 수정 |
| `docs/features/proactive/resume-yesterday/design.md` | 수정 |
| `docs/features/proactive/README.md` | 수정 |
| `docs/features/README.md` | 수정 |
| `docs/features/chat/warm-companion/design.md` | 수정 |
| `docs/features/chat/chat-flow-only/README.md` | 수정 |
| `web/src/components/chat/*.tsx` | 신규/수정 |
| `web/src/components/chat/*.ts` | 신규/수정 |
