# Hermes 계약: 동시 실행

profile 접두와 공유 listener, 동시 실행 한도의 동작을 갖는다. v1.1.2 소스로 확인했다.

## 동시 실행

### profile 접두

multiplex 에서는 listener 하나가 `/p/<profile>/...` 로 모든 profile 을 받는다.
각 경로는 접두 없는 형태와 `/p/<profile>` 접두 형태로 함께 등록된다([`api_server.py`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server.py#L3824)).

multiplex 사용 여부는 환경 변수 `GATEWAY_MULTIPLEX_PROFILES`, 기본 profile `config.yaml` 의 `gateway.multiplex_profiles` 순서로 읽는다([`config.py`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/config.py#L31)).
둘 다 없으면 기동할 때 사전 점검을 하고 켠다. profile 이 하나뿐이거나 보조 profile 이 자기 gateway 를 돌리고 있으면 단독으로 뜬다.
명시적 `false` 는 폐기돼 미설정처럼 다룬다. `gateway.standalone: true` 는 임시 호환 수단이다.
기본 profile 만 공유 listener 를 돌릴 수 있다. 이름이 붙은 profile 에서 명시적으로 켜면 기동을 거부한다.

제공 대상은 [`profiles_to_serve`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/profiles.py#L1095) 가 정한다.
허용 목록 설정은 없다. 삭제 표시가 있거나, standalone 이거나, `hermes -p <이름> gateway stop` 으로 세워 둔 profile 은 뺀다.

**새 profile 은 gateway 를 다시 띄우지 않아도 접두 아래에 열린다.**
접두를 검사하는 [`resolve_request_profile`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_profile_prefix.py#L56) 이 요청마다 제공 목록을 다시 읽기 때문이다. 목록을 읽지 못하면 404 로 거절한다.

**접두는 multiplex 를 켜지 않아도 동작한다.**
profile 별 gateway 도 자기 이름의 접두를 통과시키고 남의 이름은 404 로 거절한다.

| 요청 | 응답 |
| --- | --- |
| 자기 이름의 접두 | 200 |
| 제공하지 않는 이름의 접두 | 404 `profile_unknown`. 문구는 `Unknown or unconfigured profile` 이다 |
| 남의 profile 의 key | 401 `gateway_auth_failed` |
| 남의 profile 의 `run_id` 조회 | 404. 존재 여부를 알리지 않는다 |

접두는 소문자로 바꿔 읽는다. `hermes` 는 같은 이름의 profile 이 없으면 default 를 가리킨다.

**listener 를 세우는 것과 밖에서 접속하게 하는 것은 다른 일이다.**
바인딩 주소를 따로 정하지 않으면 컨테이너 안에서만 열린다.

#### credential 을 푸는 규칙이 달라진다

multiplex 를 끄면 profile `.env` 에 없는 credential 을 프로세스 환경에서 찾는다.
multiplex 를 켜면 profile `.env` 에 없는 credential 을 프로세스 환경으로 내려가 찾지 않는다.
profile scope 없이 credential 을 읽으려 하면 예외가 난다([`get_secret`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/secret_scope.py#L245)).

`API_SERVER_KEY` 는 접두로 고른 profile scope 에서 읽는다.
값을 읽지 못하거나 16자보다 짧으면 빈 값이 되고, 그 profile 의 요청을 모두 거절한다.

예외는 둘이다.

- `API_SERVER_HOST`, `API_SERVER_PORT` 같은 배포 설정은 프로세스 환경에서 읽는다. 목록은 [`profile_env.py`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/profile_env.py#L26) 가 갖는다.
  `API_SERVER_KEY` 는 credential 이므로 이 예외에 들어가지 않는다.
- 도구 하위 프로세스의 환경은 프로세스 환경을 바탕으로 만들고 provider credential 만 빼낸다.
  도구가 쓰는 일반 환경 변수는 계속 전달된다.

#### 보조 profile 경고와 실행 범위

multiplex 에서 보조 profile 의 `.env` 에 `API_SERVER_KEY` 가 있어도 그 profile 의 API server platform 은 켜지지 않는다([`_enable_from_env`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/config_env.py#L101)).
key 는 `/p/<profile>/` 요청의 인증에만 쓰인다. 접두 라우팅은 adapter 목록이 아니라 제공 대상 목록으로 정한다.
profile 틀의 `platforms.api_server.enabled: false` 는 없어도 되지만 두어도 라우팅과 인증이 같다.

`platform_toolsets.api_server` 는 API server 로 들어온 실행에 허용할 도구를 정한다.
이름이 비슷하지만 platform 활성화 설정과는 다르며, 이 항목을 지우면 실행의 도구 범위가 달라진다.

같은 Discord credential 을 여러 profile 에 적으면 나중 profile 의 Discord adapter 는 시작하지 않는다.
listener 주인 profile 의 Discord adapter 는 그대로 동작한다.

cron scheduler 는 multiplex 설정과 상관없이 모든 profile 을 순회한다.
개별 gateway 를 시작하지 않는 방법으로 어느 profile 의 cron 을 멈출 수 없다.

컨테이너가 기동할 때 profile 마다 s6 service 자리를 다시 만든다([`reconcile_profile_gateways`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/container_boot.py#L89)).
이 자리는 tmpfs 에 있어 컨테이너가 다시 뜰 때마다 사라진다.
default profile 은 저장된 `desired_state` 에 따라 시작하고, 이름이 붙은 profile 의 자리는 만들기만 한다. standalone 인 profile 만 자기 `desired_state` 로 시작한다. multiplex 설정은 여기서 읽지 않는다.
공유 listener 가 이미 제공하는 profile 의 gateway 를 직접 시작하면 기동을 거부한다.

#### 실행 소유자는 profile 과 key 가 함께 정한다

Hermes 는 실행을 만들 때 아래 값을 소유자 표에 남긴다([`_run_idempotency_scope`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_runs.py#L466)).

```text
sha256(profile + "\0" + expected_api_key)
```

메모리의 표에 없으면 디스크에 남은 기록으로 확인하고, 주인이 다르거나 기록이 없으면 404 를 돌려준다([`_request_owns_run`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_runs.py#L1322)).
조회, 사건 SSE, 중단, 승인, steer, 해제가 모두 같은 판정을 쓴다.
그래서 다른 profile 은 실행 번호를 알아도 그 실행의 존재 여부를 확인할 수 없다.

#### 공유 listener 가 바꾸는 경계

| 경계 | 정하는 곳 | 공유 listener 의 영향 |
| --- | --- | --- |
| 사용자 | Control Plane 의 실행 주인 | 없다 |
| 쓸 수 있는 에이전트 | Control Plane 의 권한 검사 | 없다 |
| Memory | Control Plane 이 실행마다 조립하는 `instructions` | 없다 |
| AI credential | 접두로 고른 profile scope | 유지된다 |
| API key | 접두로 고른 profile 의 `.env` | 유지된다 |
| 사용량 | Control Plane 의 실행 기록 | 없다 |
| 동시 실행 한도와 event loop | listener 와 프로세스 | 모든 profile 이 함께 쓴다 |

요청 본문은 어느 profile 로 실행할지 정하지 못한다.
Control Plane 이 권한을 확인한 에이전트에서 profile 과 접두와 key 를 꺼내는 규칙은 그대로다.

### 동시 실행 한도는 listener 단위다

`gateway.api_server.max_concurrent_runs` 가 동시에 받는 실행을 제한한다. 기본은 10 이고 0 이면 끈다([`_resolve_max_concurrent_runs`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server.py#L1169)).
그 값은 listener 주인 profile 의 설정에서 기동할 때 한 번 읽고, listener 가 하나면 한도도 하나다.

**공유 listener 로 옮기면 모든 profile 이 그 한도를 나눠 쓴다.**
넘으면 429 `rate_limit_exceeded` 와 `Retry-After: 1` 이 온다.
같은 session 의 앞 실행을 기다리는 `queued` 실행도 자리를 하나 쓴다([`active_agent_work_count`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server.py#L1077)).

한도를 끄면 실행이 메모리 한도까지 쌓이고, 그때 죽는 것은 프로세스 하나라
모든 profile 이 함께 끊긴다. 유한한 값을 두는 편이 낫다.

대화 실행 하나는 자리 하나를 쓴다.
에이전트가 `agent_delegate` 로 자식을 맡기면 부모와 자식이 같은 listener 의 한도를 함께 쓴다.
부모가 자식을 기다리는 동안에는 자리를 잡지 않는다.

### 실행에 걸리는 다른 한도

| 무엇 | 어느 단위 | 값 | 실행에 걸리는가 |
| --- | --- | --- | --- |
| 실행 스레드 | 프로세스 | 상한 없음([`_UnboundedThreadExecutor`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/turn_executor.py#L50)) | 걸리지 않는다. event loop 의 기본 thread pool 을 쓰지 않으므로 pool 을 키우는 plugin 도 필요 없다 |
| session 대기열 | session | 한 번에 하나 | 걸린다. 앞 실행이 끝날 때까지 `queued` 다 |
| `max_concurrent_sessions`(없으면 `gateway.max_concurrent_sessions`) | 프로세스 | 기본 없음 | gateway 를 띄운 profile 의 설정에 값을 두면 걸린다. 이름 붙은 profile 의 값은 공유 listener 가 [읽지 않는다](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run.py#L3134). API 실행도 [같은 자리 판정](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run_busy.py#L596)을 지나며, 429 가 아니라 받은 뒤 모델을 부르지 않고 끝난다. listener 주인 profile 에는 두지 않는다. profile 틀의 `2` 는 공유 listener 에서 쓰이지 않는 값이고, profile 별 gateway 로 되돌리면 세 번째 동시 실행부터 걸린다 |
| httpx `max_connections` | client 하나 | 100 | 실행 120개가 동시에 LLM 호출 220개를 낸 측정에서 걸리지 않았다 |

**profile 단위로 거는 한도는 없다.**
한 profile 이 자리를 다 쓰면 다른 profile 이 그만큼 못 쓴다.

Control Plane 은 이 자리를 사용자마다 나눠 쓰게 한다. 한 사용자가 동시에 맡기는 실행을 사용자 실행 한도로 묶는다([`docs/features/agent/execution/README.md`](../../../docs/features/agent/execution/README.md)).
그 한도는 Control Plane 이 제출하는 실행만 센다. native 하위 에이전트와 cron 은 세지 않는다.
Control Plane 이 대기 시간을 넘겨 먼저 끝낸 run 은 Hermes 가 끝냈다고 답할 때까지 그 사용자의 자리로 센다.
이 자리는 Control Plane 메모리에만 있어, Control Plane 이 다시 뜨면 그 run 이 Hermes 에서 끝나기 전이라도 세지 않는다.

### 동시 실행의 메모리 비용

메모리는 스레드 수가 아니라 동시에 도는 실행 수가 정한다. idle 스레드 하나의 상주 메모리는 수십 kB 다.
동시 실행 하나는 적어도 약 3.1 MB 를 쓰고, profile 하나가 처음 실행할 때 약 50 MB 가 한 번 는다.
**3.1 MB 는 하한이다.** 스킬만 올리고 MCP 서버와 대화 기록이 없는 profile 에서 측정한 값이다.
이 절과 위 httpx 의 수치는 측정한 버전과 날짜가 남아 있지 않고, v1.0.8 에서는 다시 재지 않았다.

### 측정을 되풀이할 때

- 측정용 gateway 는 운영과 다른 `HERMES_HOME` 을 임시 디렉터리에 따로 두고 s6 에 등록하지 않는다. 운영 gateway 의 상태와 섞이면 결과를 믿을 수 없다.
- s6 gateway 가 이미 있으면 `HERMES_HOME` 이 달라도 기동을 거부하므로 `--force` 가 필요하다. `--force` 로 띄운 gateway 를 `kill -9` 로 내리지 않는다. 운영 gateway 가 함께 재시작된 적이 있다. TERM 한 번이면 내려간다.
- 공식 이미지는 root 로 띄운 gateway 를 거부한다. root 가 아닌 사용자로 띄운다.
- LLM 대신 OpenAI 형태로 답하는 stub 을 두고 요청마다 고정 시간(예: 30초)을 붙잡게 한다. 그 경계로 어느 실행이 언제 시작했는지 읽을 수 있다.
- 부하 대역의 `POST /v1/runs` 제출이 동기로 막히면 한도를 채울 만큼 동시에 들어가지 못한다. 운영의 제출은 기다리지 않고 `run_id` 와 `status: started` 를 돌려준다. 이 차이를 맞추기 전에는 429 가 나오지 않거나 조회가 실패한 것을 Hermes 의 성질로 읽지 않는다.
- 정리 스크립트가 띄운 프로세스 번호(`$!`)가 비면 TERM 을 아무에게도 보내지 못해 gateway 가 고아로 남는다. 명령줄 탐색으로도 내릴 수 있게 한다.
