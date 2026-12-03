# Claude 구독 PR4 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ4 | 토큰이 있는 사용자의 비공개 에이전트 둘, 공개 에이전트 하나, 다른 사용자의 비공개 에이전트 하나 | `ProviderCredentialReflectorTest` 의 쓰기 사례를 돌린다 | 비공개 에이전트 둘에만 `PUT` 이 가고, 나머지는 `DELETE` 만 받는다 | 백엔드 통합 테스트(대역 대시보드 클라이언트) | worker | 없음 | PR 전 |
| REQ4 | 관리 표식이 있는 임시 profile | `test_dashboard_profile_api_model_provider_credentials.py` 의 쓰기 사례 | env 줄, 플러그인 폴더, 설정, 표식이 생기고 같은 값은 `changed:false` | hermes unittest | worker | 없음 | PR 전 |
| REQ11 | 토큰 항목과 `RUNNING` 실행이 있는 에이전트 | 지우기 뒤 주기를 돌리고, 실행을 끝낸 뒤 다시 돌린다 | 처음에는 그 에이전트에 `DELETE` 가 없고 항목이 "지우는 중", 끝난 뒤 `DELETE` 가 가고 항목이 사라진다 | 백엔드 통합 테스트 | worker | 없음 | PR 전 |
| REQ11 | "지우는 중" 항목 | 주기 전에 새 토큰을 넣는다 | 항목이 "입력됨" 이고 `DELETE` 대신 `PUT` 이 간다 | 백엔드 통합 테스트 | worker | 없음 | PR 전 |
| REQ12 | 공개로 바뀐 에이전트, 주인 항목이 없는 에이전트 | `reconcileAll` 을 부른다 | 두 에이전트에 `DELETE` 가 가고, 선언을 읽지 못한 주기는 아무것도 보내지 않는다 | 백엔드 통합 테스트 | worker | 없음 | PR 전 |
| REQ13 | 토큰 항목이 있는 사용자와 그 비공개 에이전트 | 정리 참여자를 정리 트랜잭션 안에서 부른다 | 에이전트마다 `DELETE` 가 가고 칸이 비며, `DELETE` 가 실패하면 칸이 남는다 | 백엔드 통합 테스트 | worker | 없음 | PR 전 |
| REQ19 | profile `model.provider` 가 Anthropic 직접 호출인 profile, 보조 vision 이 지정된 profile | plugin 테스트의 거절 사례와 쓰기 뒤 설정을 본다 | 거절이 `PROVIDER_READS_TOKEN`, `IMAGE_NOT_NATIVE` 이고, 쓴 profile 의 플러그인 설정이 `extra_usage: stop`, `extra_usage_reserve_percent: 95` 다 | hermes unittest | worker | 없음 | PR 전 |
