# 모델 왕복 보고 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ9 | 가짜 Control Plane 과 Hermes hook 대역 | `test_fos_ctx_model_calls.py` 의 도구 세 번 뒤 답 사례 | 왕복 넷과 예상 수 4 인 종료 표식이 서명과 함께 가고, hook 은 전송을 기다리지 않는다 | 로컬 Python | worker | 없음 | PR 전 |
| REQ9 | 고정 Hermes 소스 | `HERMES_SOURCE` 를 주고 `test_hermes_runs_stream_contract.py` 실행 | 실제 사용량 요약에서 Anthropic, Codex 미적중은 0, 중계 공급자 0 은 모름이다 | 로컬 Python | worker | Hermes 소스 받기 | PR 전 |
| REQ9 | H2 테스트 스키마 | `ModelTraceEndpointTest`, `ModelTraceIntakeTest`, `ModelRoundTripsTest` | 토큰이나 서명이 없거나 profile 이 다르면 버리고, 루트와 등록 자식 session 에 붙이며, 중복과 역순을 한 번만 저장하고 완전성을 예상 수와 연속 순번으로 판정한다. 일반 실행 트리 사건 조회에는 새 종류가 나오지 않는다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ9 | 배포한 Control Plane 과 plugin | 묶음 평가를 한 번 돌리고 평가 문항 실행의 모델 왕복 줄을 본다 | 왕복 줄과 종료 표식이 있고 캐시 읽기 칸이 찼는지 비었는지가 보인다 | 운영 | 코디네이터 | PR2 배포, 플러그인 갱신 | 배포 뒤 |
