# PR9b2 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ8 | 최상위 `https://www.example.com` 안에 `https://login.example.com` 끼워진 화면의 아이디, 비밀번호 칸 | `LoginFillTest` 의 끼워진 화면 넣기 사례를 돌린다 | 그 화면 공간에서 초점을 주고 넣으며 제출 좌표에 틀 위치가 더해진다 | 가짜 CDP 단위 테스트 | worker | 없음 | PR 전 |
| REQ8 | 다른 등록 도메인, 부모 하나가 다른 등록 도메인인 중첩, 숨은, http 끼워진 화면의 칸 | `LoginFramesTest` 와 `LoginFillTest` 의 거절 사례를 돌린다 | 그 화면 공간을 만들지 않고 값을 넣지 않는다 | 가짜 CDP 단위 테스트 | worker | 없음 | PR 전 |
| REQ8 | 실제 Chromium(Playwright 1.63)의 로컬 https 화면: 같은 사이트, 다른 사이트, 중첩, `display:none`, `visibility:hidden`, `aria-hidden`, 덮인, 배율 있는 끼워진 화면 | 세션 임시 폴더의 측정 스크립트로 프레임 트리, 틀 요소 판정 함수, 좌표, 초점과 글자 넣기를 본다 | 설계 "PR9 같은 등록 도메인의 끼워진 화면" 의 측정 결과와 같다 | 로컬 Chromium | worker | 없음 | PR 전 |
| REQ8 | 칸이 든 끼워진 화면 호스트가 막는 사이트(같은 등록 도메인의 계정 설정) | `LoginFillTest` 의 막는 사이트 사례 | 넣지 않는다 | 가짜 CDP 단위 테스트 | worker | 없음 | PR 전 |
| REQ8 | Apple 로 로그인하는 사이트의 간편 로그인 흐름(`appleid.apple.com`) | 배포 뒤 사람 계정으로 카드에서 Apple 계정 값을 넣는다 | 끼워진 화면 칸에 값이 들어가고 로그인이 이어진다 | 운영 배포 | 코디네이터 | 배포 | PR 뒤 |
