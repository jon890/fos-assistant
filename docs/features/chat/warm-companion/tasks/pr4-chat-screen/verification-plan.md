# 따뜻한 동반자 PR4 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ9 | 로그인한 검사 사용자의 기본 대화 | `web/test/browser/warm-chat-screen.spec.ts` 의 위 막대 사례를 휴대폰(360px)과 넓은 화면 프로젝트로 돌린다 | 휴대폰 기본 대화 위 막대에 얼굴과 앱 이름이 보이고 맡긴 일 줄 자리가 그대로다. 사용 사례 화면과 넓은 화면에는 얼굴이 없다. 기본 비서 답에 이름표가 없다 | 로컬 브라우저 테스트(가짜 Hermes, 빌드한 웹) | worker | 없음 | PR 전 |
| REQ9 | 브라우저를 쓰는 답(상태 줄), 보관함 대화 | `web/test/browser/browser-card.spec.ts`, `web/test/browser/shell.spec.ts` 의 상태 줄과 보관함 사례 | 상태 줄이 보이는 동안 얼굴과 앱 이름이 함께 숨고, 보관함 대화에는 얼굴이 없다 | 로컬 브라우저 테스트(가짜 Hermes, 빌드한 웹) | worker | 없음 | PR 전 |
| REQ10 | 문단, 표, 문단인 가짜 Hermes 답과 결과 블록 답 | `warm-chat-screen.spec.ts` 의 말풍선 사례와 `web/test/node/chat-markdown-plugins.test.ts` | 사람 말풍선은 주색 바탕 오른쪽, 답 글은 흰 말풍선 왼쪽, 표와 결과 카드는 말풍선 밖이다. 두 밝기에서 말풍선 글 대비 4.5:1 이상 | 로컬 브라우저 테스트와 Node 테스트 | worker | 없음 | PR 전 |
| REQ10 | 도구 사건 사이에 멈춤이 있는 가짜 Hermes 답 | `warm-chat-screen.spec.ts` 의 작업 과정 사례와 `web/test/browser/activity-progress.spec.ts` | 도는 동안 청록 알약 한 줄에 지금 하는 일과 걸린 시간이 보이고 누르면 펼쳐진다. 끝나면 접힌 상자 줄이다. 알약 글 대비 4.5:1 이상 | 로컬 브라우저 테스트(가짜 Hermes) | worker | 없음 | PR 전 |
| REQ11 | 로그인한 검사 사용자의 기본 대화 | `warm-chat-screen.spec.ts` 의 탭 바와 입력창 사례, 기존 `web/test/browser/mobile-composer.spec.ts` | 입력창 모서리 28px 와 그림자, 골라진 탭에만 알약, 탭 높이 44px 이상, 넓은 화면 옆 막대의 알약. 키보드 위 탭 바 동작은 기존 테스트 그대로 통과 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ9, REQ10, REQ11 | PR4 배포 | 실제 휴대폰으로 기본 대화를 한 번 연다 | 360px 실제 모양이 테스트 사진과 같다 | 운영 배포 뒤 실제 휴대폰 | 코디네이터 | 배포: PR4 머지 뒤 | PR 뒤 |
