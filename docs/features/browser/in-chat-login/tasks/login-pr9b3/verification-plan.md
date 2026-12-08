# 대화 안 로그인 PR9b3 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ30 | 동의 판단(허용 단추와 "허용을 눌러 계속하세요" 글)이 나오는 가짜 판단과 계정 로그인 탭 | `LoginJudgingTest` 의 동의 사례를 돌린다 | 카드 단계 `CONSENT`, 항목 글과 허용 단추 id 가 응답에 있고, 서버는 허용 단추를 누르지 않는다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ30 | 동의 카드의 허용 단추 id | `LoginApprovalsTest` 의 동의 허용 사례 | `action` 으로 받은 id 의 단추만 누른다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ26, REQ30 | 사이트 줄에 방식이 없는 처음 조합의 계정 고르기 화면 | `AccountPicksTest` 의 처음 조합 사례 | 누르지 않고 카드 `ACCOUNT` 로 간다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ26, REQ30 | 로그인한 적 있는 조합, `consent.items` 가 있는 계정 고르기 | `AccountPicksTest` 의 동의 안내 사례 | 누르지 않는다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ30 | 저장 아이디와 같은 글의 항목이 둘 | `AccountPicksTest`, `AccountItemsTest` 의 같은 글 사례 | 누르지 않는다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ30 | 다른 사용자의 key 로 만든 계정 HMAC 이 사이트 줄에 있음 | `AccountPicksTest` 의 다른 사용자 사례 | 누르지 않는다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ30 | 기억한 계정이 화면에 없고 이름만 같은 다른 계정이 있음 | `AccountPicksTest`, `AccountItemsTest` 의 화면에 없음 사례 | 누르지 않는다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ26, REQ30 | 로그인한 적 있는 조합, 저장 아이디와 같은 항목 하나, 또는 기억한 계정 항목 하나 | `AccountPicksTest` 의 고르는 사례 | 그 항목 하나를 누르고 끝나면 기억할 HMAC 을 둔다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ30 | 모델이 동의 화면을 놓친 판단(계정 고르기, 동의 없음, 항목에 허용 단추) | `AccountPicksTest` 의 동의를 놓친 사례 | 허용 단추를 누르지 않는다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ26 | 서버만 배포되고 웹 카드는 아직인 상태의 동의, 계정 응답 | `web/test/unit/handoff-login.test.ts` 의 새 단계 사례 | 응답 검사가 받아들이고 큰 "화면에서 직접 할게요" 로 그린다(`screen: primary`) | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ26 | 계정 로그인 탭이 동의나 맞는 항목 없는 계정 고르기 | `AccountPicksTest` 의 `afterAccountTab` 사례, `SavedLoginFillTest` | 그 단계로 멈추고 다른 방식으로 넘어가지 않는다 | 로컬 단위 테스트 | worker | 없음 | PR 전 |
| REQ26 | 실제 제공자 계정으로 바로 로그인하는 사용자 | 배포 뒤 사람 계정으로 Google 로 LinkedIn 같은 사이트에 바로 로그인을 한 번 왕복 | 계정 고르기 화면에서 기억한 계정을 서버가 고르거나 처음 조합이면 카드로 묻는다 | 운영 배포 뒤 사람 계정 | 코디네이터 | 배포(PR9b4 머지 뒤) | PR 뒤 |
