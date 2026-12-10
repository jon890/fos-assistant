# Phase 03. 결정 기록, 흐름 문서와 브라우저 테스트

**Execution profile**: standard

## 목표

새 화면 꼴을 결정 기록과 흐름 문서에 옮기고, 앞 phase 가 고친 브라우저 테스트를 데스크톱과 모바일 두 폭으로 돌린다.

**범위 외**: 코드 변경. 테스트가 실패하면 phase 02 의 파일을 고치는 커밋을 따로 더한다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ5, REQ6, REQ8, REQ11

**근거 문서**: `docs/features/browser/handoff-screen/design.md` 의 DECISION1 과 "다른 기능 문서의 고침", `docs/adr/INDEX.md` 의 작성 규칙

- 새 ADR 은 `ADR-<YYYYMMDD>-<슬러그>.md` 이고 목록(`web/docs/adr/INDEX.md`)은 스크립트가 만들지 않아 직접 고친다. 대체된 ADR 은 `web/docs/adr/archive/` 로 옮기고 파일 이름과 식별자는 그대로 둔다.
- 이 PR 은 화면 흐름을 바꾸므로 `검사:전체` 라벨을 붙인다(설계 PR 나눔 1번).

## 의도 메모

- 실제 휴대폰에서만 보이는 동작(키보드가 올라온 높이, 뒤로 가기, 붙여넣기 권한, 두 손가락 크게 보기)은 브라우저 테스트가 만들 수 없어 배포 뒤 사람 확인으로 README 에 남긴다.
- 개발 서버의 가짜 해제와 재마운트에서 이력 칸이 빠지지 않는지는 빌드 결과로 도는 브라우저 테스트가 잡지 못해 개발 서버로 한 번 돌린다.

## 작업 항목

### 1. `web/docs/adr/ADR-20261210-handoff-stage.md`(신규)

넘겨받은 화면과 보기 화면은 한 껍데기와 얇은 줄로 열고(휴대폰 화면 전체, 데스크톱 카드 자리, 도구 줄과 "새 창으로 열기" 없음), 열린 동안 Esc 는 어디서든 화면만 접고 뒤로 가기도 화면만 접는다. 넘기기 화면은 한 번에 하나이고 주소 바뀜 기준은 넘기기 번호마다 대화 화면 hook 이 든다는 앞 결정은 옮겨 남긴다. `web/docs/adr/ADR-20261204-handoff-in-card.md` 를 `web/docs/adr/archive/` 로 옮기고 상태를 대체로 바꾼다. `web/docs/adr/INDEX.md` 의 두 표를 고친다.

### 2. 흐름 문서

`docs/features/browser/user-browser/flow.md` 의 "대화 위 화면" 과 "로그인 화면", `docs/features/browser/in-chat-login/flow.md` 의 로그인 화면 단추, `docs/features/browser/browser-lock/flow.md` 의 띠가 얇은 줄로 옮긴 것을 새 꼴로 고친다. 옛 ADR 을 가리키는 링크도 새 ADR 로 맞춘다.

### 3. 기능 문서

`docs/features/browser/handoff-screen/README.md` 에 1번 구현과 배포 뒤 사람 확인 항목을 적는다. `design.md` 의 `watchHandoffTab` 을 지금 이름 `watchHandoffScreen` 으로 고친다. 계획 폴더 `docs/features/browser/handoff-screen/tasks/stage-ui/` 를 지운다.

## 검증

```bash
node --test test/repo/doc-files.test.ts test/repo/doc-links.test.ts test/repo/adr-index.test.ts test/repo/doc-references.test.ts
cd web && orch slot heavy -- pnpm test:browser handoff-card.spec.ts login-card.spec.ts browser-card.spec.ts task-card.spec.ts room-follow-ups.spec.ts user-browser-screen.spec.ts my-files chat-attachment.spec.ts generated-image.spec.ts
cd web && BROWSER_WEB_SERVER=dev orch slot heavy -- pnpm test:browser handoff-card.spec.ts --project mobile
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/docs/adr/ADR-20261210-handoff-stage.md` | 신규 |
| `web/docs/adr/archive/ADR-20261204-handoff-in-card.md` | 신규 |
| `web/docs/adr/ADR-20261204-handoff-in-card.md` | 삭제 |
| `web/docs/adr/INDEX.md` | 수정 |
| `docs/features/browser/user-browser/flow.md` | 수정 |
| `docs/features/browser/in-chat-login/flow.md` | 수정 |
| `docs/features/browser/browser-lock/flow.md` | 수정 |
| `docs/features/browser/handoff-screen/README.md` | 수정 |
| `docs/features/browser/handoff-screen/design.md` | 수정 |
