# Phase 04. 문서를 지금 동작에 맞추고 계획서를 지운다

**Execution profile**: standard

## 목표

연결 카드의 지금 동작을 기능 README 에 옮기고, ADR 결과 모양 행에 `connection` 을 더한 날과 까닭을 적은 뒤 이 계획 폴더를 지운다.

**범위 외**: 코드 변경.

## 컨텍스트

**요구사항**: REQ17

**근거 문서**: `docs/features/browser/in-chat-login/spec.md` 의 "결정 기록 연결"(DECISION45, DECISION46 행), `docs/features/browser/in-chat-login/design.md` 의 "PR5 연결 칸을 대화에서 받기"

- 기능 README 는 지금 동작만 적는다. "남은 것" 절의 PR5 줄을 지우고 연결 카드 절을 더한다. 상태 줄은 PR4 가 남아 "일부 구현" 그대로다.
- ADR 의 결과 모양 행 고침은 "대체된 부분" 줄로 날짜와 함께 남긴다(이 ADR 의 다른 대체 줄을 따른다).
- 구현이 설계와 다르면(카드 응답 칸, 돌아오는 화면이 창을 닫는 방법, 선택지 칸의 링크, 승인 실행 결과 제외) 설계의 PR5 절을 같은 커밋에서 고친다.

## 작업 항목

### 1. `docs/features/browser/in-chat-login/README.md`

연결 카드 절(뜨는 때, 단추와 칸, 만드는 방법, 저장 뒤 이어 가기, 실패 문구, 다른 대화의 카드)과 카드 API 표의 `GET .../connection` 행, 알려진 한계(승인 실행 결과는 카드가 뜨지 않음)를 더한다. "남은 것" 의 PR5 줄을 지우고, "배포 뒤 확인" 에 커리어 GitHub 연결 카드 확인을 더한다.

### 2. `docs/adr/ADR-20261111-connector-handoff.md`

결과 모양 행의 대체 줄에 탭 없는 `connection` 을 더한 날(2026-12-03)과 까닭(스펙 DECISION45, DECISION46)을 적는다.

### 3. `docs/features/browser/in-chat-login/design.md`

구현과 다른 곳만 PR5 절에서 고친다.

### 4. 계획 폴더 삭제

`docs/features/browser/in-chat-login/tasks/pr5-connection-card/` 를 지운다.

## 검증

```bash
node --test test/repo/doc-files.test.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
| `docs/adr/ADR-20261111-connector-handoff.md` | 수정 |
