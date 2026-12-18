# phase 4: 카드 계약과 화면

## 계약과 서버

- `contracts/control-plane/chat.yaml` 의 `LoginCardState` 에 `humanTitle`(판단이 고른 화면 글, 넣은 값으로 가림)과 `choices`(판단이 고른 화면 단추, `{id, label, use}`)를 더한다. 변경 조각 `contracts/changes/provider-login-done.minor.md`.
- `choices` 는 모든 단계에서 판단의 `buttons` 가운데 금지 아닌 쓰임이다. 사람이 고르면 `action` 입구로 누른다(`LoginApprovals.action` 을 승인 화면 밖으로 넓힌다).
- 승인 패널(`approval`)은 판단이 승인 기다림(`approval` 단계)일 때만 둔다.
- 간편 로그인의 머리줄(`provider`)은 계정 탭을 판단할 때(`service: provider`)만 둔다.

## 화면

- 제목: `humanTitle` 이 있으면 `<사이트>에 "<화면 글>" 화면이 떴어요`. 없으면 단계 중립 문구 하나.
- 본문: 판단의 물음(`siteMessage`). 없으면 단계 중립 문구.
- 단추: `choices` 의 화면 글 그대로와 그만할래요.
- 휴대폰 그림과 문구는 `approval` 이 있을 때만(이미 고침, `approval-panel.tsx`).
- 점검 웹 3, 4, 5, 8, 9, 12, 13: 끝 아님 오류 통과 목록, "화면 열기" 이름, 큰 화면 열기 먼저, 거절 안내 지우기, 다 했어요 뒤 안내, `humanText` 지우기, 문서.

## 확인

- `pnpm --dir web typecheck`, `pnpm --dir web test:node`, `pnpm --dir web contracts:lint`
- 브라우저: `login-card.spec.ts`, `login-card-verification.spec.ts` 를 데스크톱과 모바일로. 사람 할 일 카드에 휴대폰 문구 없음, 승인 카드에는 있음, `choices` 단추를 누르면 그 번호를 보냄.
