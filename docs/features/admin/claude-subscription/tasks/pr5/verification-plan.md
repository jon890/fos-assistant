# Claude 구독 PR5 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ7 | 개인 구독 범주를 쓸 수 있는 합성 사용자와 비공개 에이전트, 실측 실패 글을 `output` 에 돌려주는 가짜 Hermes | 한도(재설정 시각 있음과 없음), 인증, 쓸 수 없음, 결제, 과부하 글마다 대화 turn 을 보내고 실행 줄, 알림 줄, Hermes 요청 수를 읽는다 | 스펙 REQ7 의 안내가 각각 알림 줄로 남고 실행 줄은 실패, 같은 실행의 Hermes 요청은 한 번. 관리자 알림은 쓸 수 없음에서만 | 격리된 backend 테스트(H2) | worker | 없음 | PR 전 |
| REQ7 | 고정 Hermes, 고정 provider 플러그인, 가짜 Claude Code CLI, 가짜 외부 endpoint | `hermes/tests/claude_subscription_live/run.py` 를 CI 단계와 같은 명령으로 돌린다 | 여유 비율, 사용량 모름, 한도, 결제, 인증, 플러그인 없음, 토큰 없는 profile 의 실제 실패 글이 선언 `failures` 의 기대 종류(쓸 수 없음 포함)로 분류된다 | 로컬 프록시 격리, CI 의 네트워크 격리 | worker | 없음(고정 소스를 받는다) | PR 전 |
| REQ8 | 같은 준비, 가짜 대시보드 클라이언트 | phase 03 의 `ProviderCredentialFailuresTest` 사례(번호 같음, 번호 다름, 줄 어긋남, 겹친 새 저장, 다른 실행 도는 중, 다시 넣기) | 거절은 조건을 모두 채울 때만, 알림은 다시 넣기 전까지 하나, `DELETE` 없음, 새 토큰이면 "입력됨" | 격리된 backend 테스트 | worker | 없음 | PR 전 |
| REQ9 | 넣은 날이 335일 전인 합성 항목, 고정 시계 | 점검을 두 번 돌리고 알림과 항목을 읽는다. 범주를 끄고 다시 돌린다 | 알림 하나, 두 번째에도 하나, 꺼졌으면 없음 | 격리된 backend 테스트 | worker | 없음 | PR 전 |
| REQ10 | 비용 방식이 API 인 에이전트, 개인 구독 provider 와 `[1m]` 꼬리가 붙은 모델의 성공 결과, 가격표 대역 | 완료를 기록하고 실행 목록과 트리 응답을 읽는다 | 청구액 비움, 환산액과 가격 버전 채움, 비용 방식 `SUBSCRIPTION`, `providerLabel` 이 선언 이름 | 격리된 backend 테스트 | worker | 없음 | PR 전 |
| REQ20 | REQ7 의 실측 준비 | 한도와 결제 실패 실행 동안 가짜 외부 endpoint 요청 수를 센다. 토큰을 쓴 profile 의 위임 경로를 고정 Hermes 함수로 푼다. 같은 profile 에서 공용 provider 의 압축 보조 호출을 일으킨 뒤 외부 요청을 본다 | 실패 중 외부 요청 0, 자식 경로는 부모를 이어받음. 공용 압축 보조 호출은 OpenRouter 대역에 요청을 보냈고(대조) Anthropic 주소는 없음 | 로컬 프록시 격리, CI 의 네트워크 격리 | worker | 없음(고정 소스를 받는다) | PR 전 |
| REQ20 | 고정 Hermes 소스 | `node scripts/checks/check-hermes-contract.ts` | 보조 호출과 위임의 함수와 상수가 그대로라 통과 | 로컬 | worker | 없음 | PR 전 |
| REQ7, REQ8, REQ10 | 운영 파일럿 계정 | 계정 주인의 비공개 에이전트에서 Claude 를 고른 대화의 실행 기록과 사용량 화면을 본다 | 실행 줄 provider 가 "Claude 구독", 구독 환산 금액 | 운영 | 코디네이터 | 배포(이 PR 과 운영 provider 플러그인 설치) | PR 뒤 |
