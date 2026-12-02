# Claude 구독 PR3 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ2 | 관리자가 개인 구독 범주를 켠 그룹, 가짜 선언 | `PUT /api/v1/ai-subscriptions/{선언 id}` 에 형식이 틀린 값을 보내고 `provider_credentials` 를 읽는다 | `SUBSCRIPTION_TOKEN_FORMAT`, 칸이 비어 있음 | backend 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ2 | 같은 그룹 | 맞는 합성 값을 넣고 `GET` 한다 | 상태 `ACTIVE`, 앞부분, 넣은 날이 보이고 원문은 없음 | backend 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ2 | 범주를 켜지 않은 그룹, 남은 토큰 없음 | `GET` 과 설정 화면 | 빈 목록, 설정에 "AI 구독" 줄 없음 | backend 테스트, 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ2 | 켰다가 끈 그룹, 남은 토큰 | `PUT` 과 `DELETE` | `PUT` 은 `SUBSCRIPTION_NOT_OFFERED`, `DELETE` 는 성공 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | 가짜 응답 | "AI 구독" 화면에서 틀린 값, 맞는 값을 넣는다 | 칸 아래 형식 안내, 저장 뒤 "입력됨" 과 앞부분, 넣기 전후 초과 사용 안내 | 브라우저 테스트 `ai-subscription-settings.spec.ts` | worker | 없음 | PR 전 |
| REQ3 | 합성 토큰 | 넣은 뒤 모든 표의 문자열 칸, 응답 본문, 캡처한 로그를 찾는다 | 원문이 어디에도 없음 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ3 | KEK 없는 설정 | 넣기 | `SUBSCRIPTION_TOKEN_UNSTORABLE`, 칸이 비어 있음, 화면에 "지금은 토큰을 저장할 수 없어요" | backend 테스트, 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ13 | 토큰을 넣은 합성 사용자 | 사용자 정리를 돌린다 | 사용자 줄과 칸이 사라짐. profile 사본 지우기는 PR4 가 더한다 | backend 통합 테스트 | worker | 없음 | PR 전 |
| REQ3 | 데이터 key 를 풀지 못하는 cipher | 넣기 | `SUBSCRIPTION_TOKEN_UNSTORABLE`, 칸이 비어 있음 | backend 통합 테스트 `AiSubscriptionTest` | worker | 없음 | PR 전 |
| REQ3 | 형식이 틀린 값 | 넣은 뒤 오류 응답 본문과 로그를 찾는다 | 넣은 값이 없음 | backend 통합 테스트 `AiSubscriptionTest` | worker | 없음 | PR 전 |
| REQ2, REQ3 | 오류 코드 셋 | 화면 문구 표를 부른다 | 형식, 저장할 수 없음, 넣을 수 없음 문구가 해요체로 나옴 | `web/test/unit/error-message.test.ts` | worker | 없음 | PR 전 |
| REQ2 | 배포한 설치에서 관리자가 범주를 켬 | 설정 "AI 구독" 을 연다 | 선언의 안내 문구가 보임. Hermes 묶음을 backend 보다 먼저 배포해야 한다 | 운영 | 코디네이터 | 배포 | 배포 뒤 |
