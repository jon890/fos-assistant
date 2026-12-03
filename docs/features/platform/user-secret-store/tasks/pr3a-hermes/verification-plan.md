# 사용자 비밀값 보관 PR3a 인수 검증 계획

PR3a 는 Hermes 묶음만 바꾼다. 원격 도구 호출이 Control Plane 중계를 거쳐 도는 것과 옮기기 로그의 수는 PR3b 의 인수 검증이 본다.
여기서는 대시보드가 맡는 경계(중계 정의 설치, 원격 사본 지우기, 카탈로그)와 옛 Control Plane 과의 호환을 본다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ7 | 합성 원격 플러그인과 합성 값, 시험 profile | `hermes/tests/test_connector_relay_binding.py` 의 `relay_url` 설치 사례를 돌린다 | 정의가 중계 주소(앞 경로 조각이 있어도)를 가리키고 헤더가 비었으며, profile 파일과 설정 백업에 합성 값이 없다. 이름 대응의 그 서버에 `credential: true` 가 있다. 칸 없는 원격 플러그인과 로컬 플러그인의 `relay_url` 은 400 이다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ7 | 옛 Control Plane 요청(`bind.values`, `bind.vault`) | 같은 파일과 `test_dashboard_profile_api_connector_binding_install.py` 의 기존 사례 | 지금과 같은 정의와 사본을 쓴다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ7 | 원격 카탈로그 항목 | `hermes/tests/test_connector_manifest.py` 의 카탈로그 사례 | 원격 항목에 `remote.url` 과 칸 key 로 쓴 헤더 틀이 있고 로컬 항목에는 없다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ5 | 원격 사본 정의 바인딩, 보관 파일 없음 | `hermes/tests/test_connector_secrets.py` 의 원격 export, purge 사례 | export 가 `env` 와 사본 값을 주고, purge 뒤 정의가 중계 정의, `.env` 사본 없음, `restart_required` 참, 다시 보내면 바뀌는 것이 없다. 바꾸지 못하는 바인딩이 섞이면 아무것도 쓰지 않는다. `.env` 나 이름 대응을 쓰기 전에 멈춘 바인딩은 다시 보내면 마저 고쳐지고 `restart_required` 가 참이다. 다른 중계 주소의 정의는 새 주소로 바뀐다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ5 | 기동 이관 | `test_connector_relay_binding.py` 의 기동 이관 사례 | 원격 사본 정의와 원격 중계 정의를 모두 그대로 둔다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ8 | 위 사례들 | 각 테스트가 응답, 로그 출력, profile 파일, 백업에서 합성 값을 찾고, 응답, 로그, `.env`, 이름 대응에서 중계 표식을 찾는다 | 찾지 못한다 | 로컬 python unittest | worker | 없음 | PR 전 |
| REQ7 | Hermes 묶음 전체 | PR CI 의 Hermes 테스트와 계약 검사 | 통과 | CI | worker | push | PR 뒤 |
