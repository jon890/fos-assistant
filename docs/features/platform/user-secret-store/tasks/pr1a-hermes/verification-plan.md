# 사용자 비밀값 보관 PR1a 인수 검증 계획

PR1a 는 Hermes 묶음만 바꾼다. 스펙의 인수 조건 가운데 Control Plane 이 함께 있어야 관측되는 부분(데이터베이스 암호문, 값 받기 경로의 거절, 옮기기 로그의 수)은 PR1b 의 인수 검증이 본다.
여기서는 Hermes 묶음이 맡는 경계와 옛 Control Plane 과의 호환을 본다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 합성 플러그인과 합성 값, 시험 profile | `hermes/tests/test_connector_relay_binding.py` 와 `test_connector_secrets.py` 의 설치와 purge 사례를 돌린다 | `config.yaml`, `.env`, 설정 백업, 보관 파일 디렉터리에 합성 값이 없다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ3 | 대역 MCP 서버와 대역 값 받기 서버 | `hermes/tests/test_connector_launcher_relay.py` 를 돌린다 | 값 없이 `tools/list` 가 되고, 표식 있는 호출 뒤 자식 env 에 값이 있으며, 표식 없는 호출은 자식에 닿지 않는다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ3 | fos-ctx 와 이름 대응 | `hermes/tests/test_fos_ctx.py` 의 `_fos_credential` 사례 | `credential: true` 서버에만 표식이 들어가고 그 밖에는 모델 인자가 `null` 로 덮인다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ3 | Hermes v0.23.5 소스 | `node scripts/checks/check-hermes-contract.ts` | `modify` 병합, `tool_call` 중계의 hook, 닫힌 스키마 거절, MCP 인자 전달 지점이 계약과 같다 | 로컬(스크립트가 Hermes 소스를 받는다) | worker | 없음 | PR 전 |
| REQ4 | 중계 정의 바인딩과 옛 보관 파일 정의 바인딩 | `test_connector_call.py`, `test_connector_execute.py`, `test_connector_events.py`, `test_connector_snapshot.py` 의 본문 `values` 사례 | 본문 값이 자식 env 에 가고, 본문 없는 옛 요청은 지금과 같은 결과다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ5 | 보관 파일, `.env` 사본, 풀 수 없는 파일, 원격 바인딩 | `test_connector_secrets.py` 와 `test_connector_relay_binding.py` 의 기동 이관 사례 | export 의 `source` 가 경우마다 맞고, purge 가 정의를 바꾼 뒤 파일을 지우며 다시 보내면 바뀌는 것이 없다. 기동 이관이 중계 정의를 되돌리지 않는다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ8 | 위 사례들 | 각 테스트가 응답, 로그 출력, stderr 에서 합성 값과 표식을 찾는다 | 찾지 못한다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ10 | 대역 MCP 서버 | `test_connector_launcher_relay.py` 의 값 바꾸기 사례 | 같은 값이면 자식이 다시 뜨지 않고, 바뀐 값이면 다음 호출에서 새 자식이 새 값을 받는다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ3 | 운영 목록의 로컬 플러그인 | 운영 저장소 절차로 플러그인마다 값 없이 `tools/list` 를 받는다 | 모든 로컬 플러그인이 값 없이 도구 목록을 낸다 | 운영 Hermes | 코디네이터 | 머지 | PR 뒤 |
| REQ3 | 저장소 플러그인(gmail, naver-blog, naver-shopping, tossinvest, career) | 각 플러그인의 값 없는 stdio 도구 목록 테스트(`hermes/connectors/gmail/tests/bundle-stdio.test.ts`, `hermes/connectors/naver-blog/tests/bundle-stdio.test.ts`, `hermes/connectors/tossinvest/tests/bundle-stdio.test.ts`, `connectors/career/plugin/src/server.test.ts` 의 standalone 사례)를 CI 로 본다. naver-shopping 은 칸이 없다 | 값 없이 도구 목록이 manifest 와 같다 | PR CI 의 플러그인 job | worker | push | PR 뒤 |
| REQ3, REQ10 | 설치로 만든 중계 정의 | `test_connector_relay_binding.py` 의 기동 사례와 `test_connector_launcher_relay.py` 를 함께 돌린다 | `values_url` 설치가 쓴 정의를 그대로 띄워 값 없이 `tools/list` 가 되고, 표식 호출로 값이 자식 env 에 가며, 값을 바꾸면 자식이 다시 뜬다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ1, REQ4, REQ5 | 옛 Control Plane 의 요청 | `bind.vault` 설치, `call` 의 `vault`, 본문 없는 events, execute, snapshot, 옛 OAuth begin 과 commit, 표식 없는 허용 답 사례(각 phase 의 테스트) | 지금과 같은 결과다(rule-66) | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ5 | 일부 profile 이 막히는 purge, 정의만 바뀌고 파일이 남은 상태 | `test_connector_secrets.py` | 409 면 어느 정의도 바뀌지 않고 보관 파일이 남는다. 다시 보낸 purge 가 `restart_required` 를 참으로 답한다 | 로컬 python unittest | worker | 없음 | PR 전 |
