# Phase 05. 문서를 맞추고 인수 검증을 한다

**Execution profile**: standard

## 목표

PR9b1 이 바꾼 동작을 기능 README, 흐름 문서, ADR 개정 줄, 설계의 PR 나눔에 맞추고, 인수 검증 계획대로 확인한다. 이 계획 폴더는 이 PR 에서 지운다.

**범위 외**: PR9b2 부터 PR9b4 의 구현.

## 컨텍스트

**요구사항**: REQ8, REQ24, REQ26, REQ31

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8, PR9 나눔과 다른 문서", `docs/adr/ADR-20261201-saved-login.md` 의 2026-12-04 개정 줄("아직 구현하지 않았고 PR9 가 구현한다")

## 의도 메모

- README 는 지금 동작만 적는다. 남은 PR 은 무엇을 하는지 한 줄씩 적는다.
- 품질 묶음 `in-chat-login` 에 문항을 더하지 않는다. 바로 로그인은 저장한 실제 계정이 있어야 하는데 평가 전용 사용자에게 없다. 배포 뒤 사람 계정 확인을 README 의 "배포 뒤 확인" 에 적는다.

## 작업 항목

### 1. 문서

- `docs/features/browser/in-chat-login/README.md`: "남은 것" 의 PR9b 줄을 PR9b2(끼워진 화면), PR9b3(동의와 계정 고르기 서버), PR9b4(그 웹 카드) 로 바꾸고, 바로 로그인과 넣는 범위를 지금 동작으로 적는다. "배포 뒤 확인" 에 저장한 Google 로 LinkedIn 에 바로 로그인과 넘어가기 알림 줄을 더한다.
- `docs/features/browser/in-chat-login/flow.md`: 다시 로그인 흐름 그림이 사이트 줄 하나만 쓴다고 그리면 방식 차례로 고친다.
- `docs/features/browser/in-chat-login/design.md`: "PR8, PR9 나눔과 다른 문서" 표의 PR9 줄과 설계 DECISION48 에 PR9b 를 PR9b1 부터 PR9b4 로 나눈 개정을 적는다(작성자 결정, 까닭: 넣는 범위와 바로 로그인, 끼워진 화면, 계약이 바뀌는 동의와 계정 고르기의 관심사와 층이 다르다). "PR9 저장한 방식으로 바로 로그인" 에 방식 사이 로그인 탭을 새로 여는 것, 제공자 칸 화면에 넣을 값이 없으면 다음 방식인 것, 알림 줄을 끝난 뒤 한 번에 남기는 것을 적는다.
- `docs/features/browser/in-chat-login/design.md` 의 "PR9 비서 도구 거절": 화면 요약 200개 규칙에 조작 대상 요소를 먼저 넣는 것을 더하고, 남는 위험에서 레이어 팝업 링크 문장을 고친다(조작 대상이면 들어간다. 알림 도구와 사이트 연결 도구의 판단에는 대상이 없어 남는다).
- `docs/features/browser/in-chat-login/design.md` 의 결정 표에 작성자 결정 줄을 더한다: 다음 방식으로 넘어가는 실패는 REQ26 의 셋뿐이고 제공자 칸 화면에 넣을 값이 없으면 멈춘다, 방식 사이에 로그인 탭을 새로 연다, 알림 줄은 끝난 뒤 한 번에 남긴다, 조작 대상 요소를 판단 입력에 넣는다.
- `docs/adr/ADR-20261201-saved-login.md`: 2026-12-04 개정 줄의 "아직 구현하지 않았고" 를 "넣는 범위의 등록 도메인과 바로 로그인은 PR9b1 이 구현했고, 끼워진 화면은 PR9b2 가 구현한다" 로 바꾼다.

### 2. 인수 검증

아래 "인수 검증 계획" 의 worker 몫을 PR 을 열기 전에 실행한다.

### 3. 계획 폴더 지우기

이 PR 의 마지막 커밋에서 `docs/features/browser/in-chat-login/tasks/login-pr9b/` 를 지운다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ8 | 대역 운전기와 합성 화면 | phase 01 테스트 실행 | 같은 등록 도메인의 다른 호스트에 넣고, 다른 등록 도메인, `http`, 막는 사이트, `credentials` 가 아닌 판단, 비밀번호 칸 둘에는 넣지 않는다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ24 | 제공자 줄 저장값 | `SavedLoginFillTest`, `BrowserReloginTest` | 제공자 줄 값이 제공자 사이트 자체의 다른 호스트 로그인 화면에 들어가고, 제공자 줄의 `RECHECK` 와 스위치가 그 제공자를 쓰는 바로 로그인을 멈춘다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ26 | 사이트 줄 없음과 저장한 제공자 둘 | `ReloginOrderTest`, `BrowserReloginTest`, `ReloginNoticesTest` | 기억한 방식, 그다음 최근 사용 차례. `wrong` 과 막힘, 단추 없음은 다음 방식, 사람 단계와 동의, 계정 고르기, 끝 확인 실패는 멈춤. 3번을 넘지 않음. 알림 줄 글과 차례 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ26 | 최근 시도 2번인 사이트 줄과 방식 셋 | `BrowserReloginTest` | 한 번만 시도하고 `RATE_LIMITED` 를 기록한다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ26 | 방식 사이 사람의 가져가기 | `BrowserReloginTest` | 남은 방식을 하지 않고 시도 목록이 남은 결과를 돌려준다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ26 | 두 사이트가 한 제공자 줄을 함께 씀 | `SavedLoginsTest`(H2) | 두 사이트의 시도가 제공자 줄의 1시간 3번에 함께 세진다(`version` 조건 갱신) | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ26 | 기억한 방식만 있는 지금 사이트 줄 | `BrowserReloginTest`, `ProviderLoginsTest` | 지금처럼 같은 제공자 단추로 다시 로그인한다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ30 | 처음 쓰는 조합, 최상위가 다른 등록 도메인인 로그인 탭 | `ProviderReloginTest` | 사이트 화면의 제공자 단추만 누르고, 다른 등록 도메인 화면이나 동의, 계정 항목은 누르지 않는다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ26 | 합성 비밀값 | `BrowserReloginTest`, `ReloginNoticesTest` | 시도 목록과 알림 줄에 아이디, 비밀번호, 주소가 없다(REQ7) | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ31 | 기존 읽기 식 | `page-read-script.spec.ts` | 읽기 식 동작이 그대로다 | 로컬 Chromium | worker | 없음 | PR 전 |
| REQ31 | 링크 300개와 레이어 팝업 화면 | `login-screen-script.spec.ts` | 대상 `ref` 를 준 요약에만 레이어 팝업 링크가 든다 | 로컬 Chromium | worker | 없음 | PR 전 |
| REQ24, REQ26 | 운영 배포와 사람의 Google 저장 로그인 | 저장한 Google 로 LinkedIn 을 처음 맡긴다 | 카드 없이 로그인되고 "Google 계정으로 LinkedIn 에 로그인했어요" 가 남는다. 동의나 계정 고르기가 나오면 카드로 멈춘다 | 운영 | 코디네이터 | 배포(PR9b1 머지 뒤) | PR 뒤 |

## 검증

```bash
node scripts/dev/check-local.ts --fast
pnpm --dir web test:browser login-screen-script.spec.ts page-read-script.spec.ts
```

**테스트 예외**: 문서와 인수 검증만 하는 phase 다. 동작 테스트는 phase 01 부터 04 가 갖고, 느린 브라우저 테스트는 위처럼 이 phase 에서 데스크톱과 모바일로 돌린다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/features/browser/in-chat-login/flow.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
| `docs/adr/ADR-20261201-saved-login.md` | 수정 |
