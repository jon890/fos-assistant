## ADR-20261012 / bodyless-request-diagnostics: 관리 bootstrap이 요청 진단 writer를 본문 없는 writer로 교체한다

- **status**: `retired`
- Date: 2026-10-12

### 폐기 (2026-12-02)

- **결정**: 운영에 연결하지 않은 본문 없는 요청 진단 addon(`hermes/runtime/`)과 그 계약 검사를 지운다. 사용자가 정했다.
- **까닭**: 2026-10-13 에 운영 gateway 구조와 맞지 않아 연결하지 않기로 한 뒤로 쓰는 곳이 없었다. 그런데도 Hermes 를 올릴 때마다 관리 bootstrap 이 기대는 내부 함수의 지문이 깨졌다. v0.23.5 에서는 함수 7곳이 바뀌어 검증하지 못한 채 표시만 남겼다.
- **운영 보호**: 지우기 전과 같다. 원래 붙어 있지 않았다. 운영 Hermes 는 오류 요청 전체를 진단 파일로 남기고, 비밀값은 v0.23.5 부터 기본 writer 가 가린다.
- **추적**: Hermes 가 전체 dump 를 끄는 공식 설정을 내는지는 [#518](https://github.com/jon890/fos-assistant/issues/518) 이 지켜본다. 생기면 그 설정을 운영 profile 에 적용한다.
- 아래는 지우기 전의 결정과 설계 기록이다. 그 안의 `hermes/runtime/` 과 계약 테스트는 이제 저장소에 없다.

### 운영 연결 보류 (2026-10-13)

- **결정 날짜**: 2026-10-13. 사용자가 정했다.
- **결정**: `hermes/runtime/` 의 writer 를 운영 gateway 에 연결하지 않는다. 당시 upstream 기본 writer 는 preflight 와 두 오류 경로에서 요청 전체를 `request_dump_*.json` 으로 남겼다.
- **까닭**: 운영 gateway 는 프로세스 하나가 모든 profile 을 처리하고 턴마다 home 과 secret scope 를 바꾼다. profile 은 dashboard API 가 동적으로 만들고 cron 자식과 dashboard 도 같은 방식이다. 기동 때 profile 하나를 정하는 관리 bootstrap 은 이 구조와 맞지 않아, 그대로 연결하면 default 가 아닌 profile 의 턴이 실패한다. 맞추려면 턴 scope 를 profile 근거로 삼도록 설계를 바꿔야 하고, 그 비용 대신 위험을 감수하기로 했다.
- **감수한 위험**: 오류가 난 요청의 원문(원고 본문, 첨부 사진, 금융 요청의 인자)이 운영 서버의 진단 파일에 남을 수 있다. 서버 자체가 침해되면 그 파일도 노출된다. v0.21.6 의 mcp stdio 검증 오류 로그에 원문 stdout 줄이 들어가는 것도 같은 위험으로 감수한다. `request_dump_*.json` 의 보존 기간과 정리 주기는 이 저장소가 정하지 않으며, 운영 저장소가 정한다.
- **다시 검토할 조건**
  - Hermes upstream 에 요청 진단 dump 를 끄거나 명시적으로 켜야만 남기는 공식 설정이 생길 때. 새 버전을 올릴 때마다 release note 와 `agent` 의 request dump 경로를 확인한다.
  - 추적은 #518 에서 한다.
- **조건이 생기면**: 그 설정을 운영 profile 에 적용하고, 이 ADR 의 상태를 갱신하고, `hermes/runtime/bodyless_*` 를 지울지 정한다.
- 이 보류 상태에서 운영 보호가 설치됐다고 보고하지 않는다. 아래 설계와 계약 테스트는 addon 이 준비된 상태로 그대로 둔다.

### v0.23 scope 경계로 다시 선언 (2026-11-17)

- **결정**: Hermes v0.23 에서 profile 문맥이 `hermes_scope` 의 scope 상태 하나로 합쳐졌다. 관리 owner 가 기대는 내부 경계를 `agent.runtime_scope.bind_profile_scope`(묶기)와 `hermes_scope.current_scope()`(확인)로 다시 선언하고, 옛 setter(`set_secret_scope`, `set_hermes_home_override`)는 기대하지 않는다(사용자 2026-11-17, Hermes 업그레이드 스펙 REQ13).
- **까닭**: 옛 setter 는 scope 가 묶여 있으면 그 profile 로 scope 전체를 옮기거나 거절해, 따로 묶고 되돌린다는 기존 계약이 성립하지 않는다.
- 공개 설치 API, writer 인자, 다섯 파일 지문은 그대로다. 운영 연결 보류도 그대로다. 근거와 검증은 [Hermes 업그레이드 설계](../../../../docs/features/platform/hermes-upgrade/design.md)의 "PR4" 와 [본문 없는 요청 진단](../../contract/runs-api.md#본문-없는-요청-진단)이 갖는다.

### v0.23.5 확인 (2026-12-02)

- 기본 writer 는 파일과 stdout 에 쓰기 전에 `redact_structured` 로 비밀값을 가린다. 전체 dump 를 끄는 공식 설정은 여전히 없고 본문과 첨부가 남을 수 있다. [#518 조사](https://github.com/jon890/fos-assistant/issues/518#issuecomment-7328733837)
- profile 비밀값 로더는 다른 곳에서 실행하도록 표시된 profile 의 `.env` 를 일반 읽기에서 제외한다. 비밀값을 조합하는 방식과 부모·자식 에이전트의 저장소 연결이 달라지면서 관리 bootstrap 이 지켜보는 함수 7곳에서 시그니처 또는 본문이 바뀌었다.
- addon 과 관리 bootstrap 은 운영 미연결 상태를 유지한다. v0.23.5 계약 검사에는 두 소스 계약이 미검증이라고 표시한다. 다시 쓰려면 profile 경계를 재설계하고 소스 지문을 다시 봉인해야 한다.

### 맥락

고정 Hermes의 preflight와 두 terminal 오류 경로는 요청 전체를 dump한다.
본문과 이미지, URL·인증 값·오류 원문을 새 요청 진단과 로그에 남기지 않고 오류 종류·크기·파트 수만 기록해야 한다.
provider 입력과 비용·기존 오류 결과, 실패 실행 기록은 보존한다.

[ADR-001](../../../../docs/adr/ADR-001-hermes를-런타임으로-두고-core를-고치지-않는다.md)의 검토 순서를 따랐다.
profile의 `HERMES_DUMP_REQUESTS`는 preflight만 제어한다. Runs API에서 사본을 지워도 생성 금지는 해결되지 않는다.
plugin hook과 PluginManager는 설치 실패를 모든 관리 interpreter의 기동 실패로 전달하는 공통 계약이 없다.
상류에 disable 또는 명시 opt-in을 제안하는 방향을 유지하되, 이번에는 관리 entrypoint에서만 내부 module 속성 교체를 허용한다.
[ADR-088](../ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-테스트로-확인한다.md)은 검증 방식의 선례이며 이 새 예외의 승인을 대신하지 않는다.

### 결정

`hermes/runtime/`에 일반 addon을 둔다. 단일 공개 설치 API는 `install_bodyless_writer(*, resolver, fingerprints)`다.
관리 bootstrap이 첫 writer 호출 전에 설치하고 process-global 소유 module이 resolver·지문·writer identity를 유지한다.
동일 resolver 객체와 지문만 멱등이며 불일치는 고정 `InstallationError`다. profile plugin cleanup에 원문 복원 함수를 주지 않는다.
Hermes core와 venv 파일, `sys.executable`과 subprocess 전역은 고치지 않는다.

| 책임 | 소유 |
| --- | --- |
| 고정 enum·숫자만 생성하는 typed writer, bounded 집계, POSIX dirfd 쓰기 | 이 저장소 |
| helper signature, lazy forward와 세 callsite의 내부 의존 선언·source 실행 검사 | `hermes/tests/hermes_contract.py`와 계약 시험 |
| 신뢰된 agent 바인딩 resolver, 독립적으로 승인·봉인한 release manifest | `fos-home-infra` |
| early bootstrap, 좁은 cron adapter, 모든 관리 interpreter와 정상 lifecycle 연결 | `fos-home-infra` |

resolver는 요청 인자·cwd·전역 profile을 보지 않고 검증한 agent 바인딩의 절대 디렉터리 또는 `None`만 돌려준다.
writer는 모든 부모를 `O_NOFOLLOW` dirfd로 열고 leaf를 `O_EXCL`, `O_NOFOLLOW`, 0600으로 만든다.
입력 복제·변경·전체 직렬화, 임의 객체의 property·str·repr 접근, 원문 fallback과 stdout 옵션은 사용하지 않는다.
추출·파일 쓰기 실패는 원문과 예외를 출력하지 않고 `None`으로 끝나며 upstream 오류 처리와 session 저장은 계속된다.
지원 형식과 불완전 집계의 의미는 [본문 없는 요청 진단](../../contract/runs-api.md#본문-없는-요청-진단)이 갖는다.

내부 교체는 공식 upstream API가 아니다. 고정 source에서 helper code·signature와 다섯 파일 지문을 검사한다.
관리 owner의 agent 초기화·constructor·close·delegate와 명시 secret/home 문맥,
cron parent·child 진입점도 같은 고정 source의 별도 일반 계약으로 선언한다.
constructor의 호출 시점 import와 명시 부모 identity가 있어야 정상 lifecycle에서 바인딩을 전달하고 해제할 수 있다.
profile 설정과 Runs API는 이 identity 수명을 제어하지 못하고 plugin hook은 필수 early 설치를 보장하지 못한다.
따라서 ADR-001의 예외 범위를 이 관리 경계까지 확장하되 core 파일과 프로세스 전역은 변경하지 않는다.
cron module의 executable 조회만 제한하는 private proxy도 공식 Hermes API가 아니다.
추가 선언은 공개 설치 API와 다섯 writer 파일 지문을 바꾸지 않는다.
관리 manifest는 source와 writer bundle·adapter·interpreter·image를 독립적으로 봉인해야 한다.
기동 중 관측한 자기 hash나 profile이 바꿀 수 있는 기대값은 신뢰 기준으로 쓰지 않는다.
설치 실패 때 bootstrap은 credential과 요청을 읽거나 main을 시작하지 않고 고정 오류로 끝낸다.
이미 만든 부모 execution은 failed로 남길 수 있으며 범용 reservation·new run·provider 횟수 0을 새 요구로 두지 않는다.

### 검증과 한계

합성 fixture는 Chat Completions, Responses, Anthropic, Gemini와 native tool 이미지 모양을 검사한다.
오류·reason canary, 입력 불변, 임의 객체·cycle·깊이·파트·검사량 제한, 0600·symlink·충돌·동시 profile·I/O 실패를 확인한다.
공식 source의 helper code와 lazy forward, 세 호출부를 분리 실행해 입력과 실패 분류·session 저장 결과를 대조한다.
함수 분리 실행은 전체 Hermes import나 실제 provider 실행을 대신하지 않는다.
추가 관리 의존은 정확한 signature·함수 AST·context-local 저장소·cron module 진입점의 source 검사다.
문맥 저장소의 `contextvars` import와 선언 이름의 module binding도 검사한다.
명시 home을 읽는 직접 helper인 `load_env_file`의 함수 AST를 추가로 선언한다.
선택한 실제 문맥 함수의 복사 문맥 격리·token 복원과 loader의 임시 home·합성 env 격리는
분리 실행으로 확인한다. 전이 의존 전체의 지문이나 builder 전체 실행을 뜻하지 않는다.
cron의 `run_one_job` signature·함수 AST와 module binding을 별도 검사한다.
실제 worker의 snapshot 소비·adoption·atomic ack·job 호출 순서와 boolean 실패 반환도
분리 실행으로 확인하되 저장소·profile 적재 대역을 실제 운영 검증으로 확대하지 않는다.
initializer의 전역 alias 전환, 부모 인자 삭제, 전역 home fallback, 프로세스 전역 interpreter 교체와
ack 게시 제거의 반례를 거절한다. 전체 agent와 실제 parent·provider 네트워크는 이 검사에서 실행하지 않는다.

현재 source와 설치 plugin의 알려진 alias 범위에 한정한다. 기존 직접 callable alias와 설치 뒤 helper 변조는 우회 반례다.
재설치는 identity 불일치를 검출하지만 실행 중 악성 코드와 임의 host 전체를 보호하는 보안 경계가 아니다.
실제 parent·s6·PM relaunch·gateway 정상 restart와 두 profile reload/unload는 private 후속 수락 조건이다.
SDK의 malformed stdout 처리와 framework의 기존 오류 로그 가림도 별도 수락 조건이다.
이 writer가 새 진단을 가리는 것만으로 SDK·framework·session·trajectory 전체가 본문 없이 남는다고 판정하지 않는다.
운영 배포와 실제 Hermes 왕복 전까지 운영 보호 완료로 보고하지 않는다.
private prototype의 합성 검증은 별도 근거이며 공개 actual main 반영과 private 활성화 수락은 아직 남아 있다.
