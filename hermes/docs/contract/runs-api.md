# Hermes 계약: Runs API

`/v1/runs` 의 요청과 조회, steer, 사진과 모델 선택, 실행 이벤트의 모양, session 삭제, 모델 호출 오류의 진단 파일을 갖는다.
따로 적지 않은 동작은 v1.1.2 소스로 확인했다. 잰 버전과 날짜를 적은 실측은 v1.1.2 에서는 다시 재지 않았다.

## Runs API

우리가 쓰는 것은 Runs API 다.

| 메서드와 경로 | 쓰임 |
| --- | --- |
| `POST /v1/runs` | 실행 제출. `input`, `session_id`, `instructions` 를 받고 202 로 `run_id`, `status: started`, `replayed` 를 준다 |
| `GET /v1/runs/{run_id}` | `status`, `session_id`, `model`, `output`, `usage` 를 준다. 언제까지 답하는지는 아래 "실행 조회가 답하는 기간" 을 본다 |
| `GET /v1/runs/{run_id}/events` | SSE. 오는 사건은 아래 "실행 이벤트가 실제로 오는 형태" 를 본다 |
| `POST /v1/runs/{run_id}/stop` | 실행 중단 |
| `POST /v1/runs/{run_id}/resolve-unknown` | 재기동으로 잃은 실행(`unknown`)을 해제한다. 아래 "session 대기열" 을 본다 |
| `POST /v1/runs/{run_id}/steer` | 도는 실행에 지시를 더한다. 아래 "도는 실행에 지시를 더하는 `steer`" 를 본다. 기능이 켜진 사용자의 답 중 입력창 글을 판단한 뒤 보낸다 |

**실행을 시작한 뒤 바꿀 수 있는 것은 중단과 `steer` 둘이다.** Control Plane 은 중단을 쓰고, 답 중 글 판단 설정(`assistant.chat.mid-turn.enabled`)이 켜져 있으면 `steer` 도 쓴다.
끝난 위임 결과는 같은 session 에 새 실행을 제출해 전한다([ADR-040](../../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md)).
응답 중에 사용자가 보낸 메시지는 그 turn 이 끝난 뒤 새 실행으로 보낸다([ADR-048](../../../docs/adr/ADR-048-응답-중에-보낸-메시지는-control-plane-이-쌓아-두고-다음-turn-으로-합쳐-보낸다.md)). 설정이 켜져 있으면 입력창 글의 의도를 판단해, 방향 바꾸기나 애매한 글을 `steer` 로 도는 실행에 넣는다([ADR-20261207 / mid-turn-intent](../../../docs/adr/ADR-20261207-mid-turn-intent.md)).
실행 Graph 는 SSE 를 그대로 받아 그리면 되고, 이를 위해 Hermes 를 고칠 일은 없다.

`instructions` 는 에이전트의 기본 프롬프트를 지우지 않고 그 뒤에 붙는다.
Control Plane 이 Memory 를 주입하는 자리가 여기다.

### 도는 실행에 지시를 더하는 `steer`

[`_handle_steer_run`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_runs.py#L1550) 과 [`steer_agent`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/session_authority.py#L1436) 가 받는다.
운영에서 확인할 항목은 [`docs/features/chat/chat/spec.md`](../../../docs/features/chat/chat/spec.md) 의 "운영 확인 항목" 이 갖는다.

| 항목 | 계약 |
| --- | --- |
| 경로 | `POST /v1/runs/{run_id}/steer` |
| 소유자 판정 | 조회, 중단과 같다. 남의 profile 이나 key 면 404 다 |
| 본문 | `input`, `message`, `text` 중 처음으로 찬 칸의 글을 읽는다. 글이 아닌 부분은 버린다. 사진은 받지 않는다. Control Plane 은 `input` 에 넣는다 |
| 받는 때 | 그 run 의 `status` 가 `running` 이고 agent 에 `steer` 가 있을 때만. 아니면 409 `run_not_accepting_steer` 다. 중단 중(`stopping`)과 Hermes 내장 승인 대기(`waiting_for_approval`)도 이 판정으로 거절한다. session 대기열 경로에서 승인 세대가 어긋나도 같은 409 다 |
| agent 를 붙이기 전 | session 대기열이 그 turn 을 시작했지만 agent 를 아직 붙이지 않았으면 글을 그 turn 몫으로 맡아 두었다가 붙일 때 넣는다. 응답은 받음(200)과 같다 |
| 빈 글 | 400 `invalid_steer_input` |
| agent 가 받지 않았다 | 409 `steer_not_accepted` |
| agent 가 예외를 던졌다 | 500 `steer_failed` |
| 성공 | `{ "object": "hermes.run.steer", "run_id", "accepted": true }` 와 `run.steered` 사건. 슬롯에 넣었다는 뜻이지 모델이 읽었다는 뜻이 아니다. 읽었다는 사건은 없다 |
| 슬롯 | agent 의 슬롯 하나에 받은 순서대로 줄바꿈으로 이어 붙인다 |
| 모델에 들어가는 때 | 둘이다. 도구 한 묶음이 끝난 직후, 그리고 다음 API 호출 직전(가장 최근 `tool` 행 바로 뒤). 도구를 부르는 중이면 그 도구가 끝날 때까지 기다린다 |
| 모양 | 별도 `role: user` 행, `display_kind: "steer"`, 본문은 `[OUT-OF-BAND USER MESSAGE …]` 표식이다. 시스템 프롬프트가 이 표식을 원래 요청과 같은 사용자 권한으로 따르라고 지시한다. session 에 저장된다 |
| 넣지 못하고 끝났다 | 중지가 아닌 끝이면 gateway 가 남은 글을 같은 run 안에서 다음 사용자 차례로 이어 돌린다([`_merge_leftover_steer`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run_busy.py#L346)). 그래서 `pending_steer` 로 돌아오지 않는다. 종료 사건에 이 칸이 있으면 이어진 글 하나로 읽는다. 조회에는 이 칸이 없다. 끝 사건을 얻지 못하면 "전달됐는지 확인 못 함" 으로 둔다 |
| 마지막으로 슬롯을 비운 뒤 받았다 | agent 가 끝 처리를 하는 동안에도 run 은 `running` 이라 200 을 준다. 그 글은 그 run 에서 쓰이지 않고, 돌아오지도 않고, 슬롯에 남아 같은 session 의 다음 run 에 들어간다 |
| 중단 | 사용자 중지(`POST /stop`)로 끝나면 넣지 못한 글을 버린다([`settle_turn_end_steer`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/interrupt_control.py#L62)). 이어 돌리지 않고 `pending_steer` 로 알리지도 않는다. gateway 종료로 끊긴 실행의 글은 버리지 않는다 |
| 위임 자식 | 부모의 `steer` 는 자식에게 가지 않는다. 자식이 도는 동안 받은 글은 자식이 끝난 뒤 부모에 들어간다. 자식에 넣는 경로는 Hermes 자체 화면 전용이다 |

**Control Plane 은 기능이 켜진 사용자의 답이 도는 중 대화 주인이 입력창에 쓴 글을 판단한 뒤 그 대화의 루트 run 에 `steer` 로 보낸다.**
`steer` 글이 원래 요청과 같은 사용자 권한으로 들어가므로 위임 결과, 도구 결과, 알림 줄, 카드 답은 보내지 않는다. 예외는 주문서 카드를 그만뒀다는 서버의 고정된 한 줄이다. 외부에서 읽은 글을 넣지 않고 대기 줄도 거치지 않는다([답 중 글 설계](../../../docs/features/chat/mid-turn-message/design.md#카드에서-그만둔-일-알리기)).
200 이면 받음, 4xx, 5xx 면 거절, 응답이 없으면 받았는지 모르는 것으로 본다. 글은 넣기 전부터 Control Plane 의 대기 줄에 있고, 거절, `pending_steer`, 중단, 모름을 모두 대기 줄로 되돌린다. 중단한 결과에 `pending_steer` 가 있으면 그 글은 들어가지 않은 것으로 본다. 흐름은 [`docs/features/chat/mid-turn-message/design.md`](../../../docs/features/chat/mid-turn-message/design.md), 결정은 [ADR-20261116 / run-steer](../../../docs/adr/ADR-20261116-run-steer.md) 와 그 운영 결정을 대체한 [ADR-20261207 / mid-turn-intent](../../../docs/adr/ADR-20261207-mid-turn-intent.md) 가 갖는다.
Control Plane 의 테스트 대역(`StubHermesRunsClient`)은 `steer` 결과와 `pending_steer` 를 낸다. E2E 의 가짜 Hermes(`test/e2e/fake-hermes`)도 steer 경로, `run.steered`, 완료와 중지 종료 사건의 `pending_steer` 를 낸다. 실행 조회에는 이 칸이 없다. 중지 때도 슬롯에 남은 글을 종료 사건으로 돌려준다. 지금 대기열 검사가 흔들리지 않게 steer 검사 입력으로 연 실행만 받고 나머지는 409 `run_not_accepting_steer` 로 거절한다. 실제 Hermes 는 도는 실행이면 모두 받는다.

#### 넣지 못한 글의 실측

2026-12-24, v0.23.5, 로컬 스택, `claude-sonnet-5-6` 로 쟀다. 도구 없이 긴 답을 쓰는 실행에 "이 낱말만 답해 줘" 를 끼웠다. 모두 200 을 받았고 Control Plane 이 `pending_steer` 를 받은 경우는 없었다.

| 끼운 때 | 횟수 | 결과 |
| --- | --- | --- |
| 답을 쓰는 중 | 4회 모두 같음 | 같은 run 이 끼운 글에 이어서 답했다. run 의 최종 `output` 은 뒤 답뿐이라 원래의 긴 답이 대화에 남지 않았다 |
| 모델 응답이 끝난 직후, 슬롯을 비우기 전 | 3회 모두 같음 | 위와 같다 |
| 슬롯을 비운 뒤, run 이 끝나기 전 | 3회 모두 같음 | 그 run 은 원래 답으로 끝났다. 끼운 글은 같은 session 의 다음 run 이 받았고, 그 run 의 최종 `output` 이 다음 질문의 답 대신 끼운 글의 답이 됐다 |
| 답을 쓰는 중 끼우고 바로 중지 | 4회 모두 같음 | `cancelled` 로 끝났지만 끼운 글의 답이 생겼다. 같은 글은 멈춘 대기 줄에도 돌아왔다. v1.0.8 소스는 중지 때 글을 버리므로 이 결과가 달라진다 |

가운데 두 시점은 틈이 짧아 `post_api_request` 와 `on_session_end` hook 에 측정용 지연 4초를 넣어 맞췄다. Hermes core 는 고치지 않았다.
Control Plane 은 아직 `pending_steer` 가 돌아온다는 전제로 정리한다. 테스트 대역과 가짜 Hermes 도 그 전제로 만들었다.

### 실행 조회가 답하는 기간

모든 `/v1/runs` 는 session 대기열(session authority)에 들어가고 실행 기록을 디스크에 남긴다. 조회는 [`run_projection`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_authority_runs.py#L92) 이 그 기록으로 답한다.

| 때 | `GET /v1/runs/{run_id}` |
| --- | --- |
| 대기와 실행 중 | `queued`, `running`, `waiting_for_approval` 을 답한다 |
| 끝난 뒤 | session 을 지우기 전까지 상태와 `output`, `usage` 를 답한다. gateway 재기동 뒤에도 남는다 |
| 도는 중 gateway 가 다시 떴다 | `unknown`. 해제 전까지 같은 session 의 뒤 turn 은 `queued` 로 멈춘다 |
| 사용자 중지, gateway 정상 종료, 해제 | `cancelled`. 종료 사건과 Control Plane 의 중지 기록으로 사용자 중지와 끊긴 실행을 나눈다 |
| 없는 실행, 남의 profile 이나 key | 404. 남의 실행이 있는지 알리지 않는다 |

조회는 `session_id`, `admission_id`, `execution_generation`, `pending_controls` 를 주고 `error`, `pending_steer` 는 주지 않는다.
`model`, `runtime` 은 같은 gateway 프로세스의 메모리에 남아 있을 때만 붙는다. 끝난 뒤 1시간까지다.
답이 일부만 나왔거나(`partial`) 끝맺지 못한 turn 은 `failed` 다.

**사건 보관분은 실행이 끝난 때가 아니라 시작한 때부터 5분을 센다.** 5분이 지났고 구독자가 없으면 1분마다 도는 [청소](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_runs.py#L1699)가 지우고, 그 뒤의 `/events` 는 404 다. 그래서 5분 넘게 돈 실행은 연결이 끊기면 끝 사건을 다시 읽지 못할 수 있다.
보관분이 있으면 다시 연결할 때 보내고 닫는다. 조회 기록의 보존 기간과는 다르다.

클라이언트가 떠나도 실행은 계속 돈다. `unknown` 에 중지를 보내면 409 `unknown_execution` 이다.

#### session 대기열

같은 session 의 실행은 한 번에 하나만 돌고 뒤 실행은 `queued` 로 기다린다. `queued` 를 중지하면 바로 취소된다.
배포 뒤 확인할 항목은 [업그레이드 스펙](../../../docs/features/platform/hermes-upgrade/spec.md)의 "배포 뒤 왕복 확인" 이 갖는다.

해제는 `POST /v1/runs/{run_id}/resolve-unknown` 에 `{"admission_id", "execution_generation"}` 두 칸을 조회 응답의 값 그대로 보낸다. 이미 해제한 같은 실행을 다시 보내도 200 이다. 두 칸이 아니면 400 `invalid_params`, 값이 어긋났거나(`stale_generation`) 기록이 없으면 409, gateway 가 내려가는 중이거나 저장소를 읽지 못하면 503 이다.

**Control Plane 은 이 차이를 `backend/core/src/main/java/com/bifos/assistant/hermes/infra/` 안에서 옮긴다.** `queued` 는 도는 것으로 읽고, `unknown` 은 해제한 뒤 조회 경로에는 모르는 run 으로, 도는 turn 에는 `REMOTE_RUN_LOST` 로 알린다. 해제한 실행은 처리 완료로 기억해 반복 조회하지 않는다.
`cancelled` 는 끝 사건(`run.cancelled`, `run.interrupted`)과 그 프로세스가 중지를 보냈는지로 나누고, 근거가 없으면 `interrupted`(실패)로 적는다.
조회에 없는 `error`, `pending_steer`, `runtime` 은 사건 스트림이 받은 끝 사건으로 채우고, 없으면 끝난 실행의 사건 보관분을 한 번 다시 읽는다. 얻지 못하면 넘어간 steer 글을 모르는 것으로 보고 끼운 글을 "전달됐는지 확인 못 함" 으로 둔다.
그 run 을 다시 묻는 쪽이 없어도 대화가 막히지 않게, 새 실행을 보내기 전에 같은 profile 에서 최근 연결 실패나 시간 초과로 끝난 실행을 해제한다.
흐름과 결정은 [`docs/features/platform/hermes-upgrade/design.md`](../../../docs/features/platform/hermes-upgrade/design.md) 와 [ADR-061](../../../backend/docs/adr/ADR-061-control-plane-이-다시-뜨면-남은-실행의-상태를-hermes-에-물어-정하고-아직-도는-실행에는-다시-붙는다.md) 이 갖는다.

**가짜 Hermes 도 현재 조회 모양만 쓴다.** 조회에서 `error`, `pending_steer` 를 빼고 기록 번호를 넣으며, `/__test/restart-hermes` 가 도는 실행을 `unknown` 으로 바꾼다.

### `/v1/runs` 에 사진을 싣는 법

**`input` 의 마지막 항목의 `content` 를 목록으로 보내면 에이전트에 간다**([`_run_user_message`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_runs.py#L813)).
다른 경로가 부르는 정규화 함수(`_normalize_multimodal_content`)는 부르지 않는다. **보내는 쪽이 정규화한 모양(`{"type": "image_url", "image_url": {"url": ...}}`)으로 보낸다.**

**`data:` 이미지는 한 실행에 10장까지다.** 11장부터는 실행 전체를 400 `invalid_params` 로 거절한다([`commit_api_images`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/session_api_media.py#L19)). 이미지로 읽히지 않는 바이트가 하나라도 있거나 합계가 `gateway.max_inbound_media_bytes`(기본 128MB)를 넘어도 같다. 장수를 바꾸는 설정은 없다.
Control Plane 은 앞 10장만 넣고 나머지는 `attachment_inspect` 로 열게 한다. v0.23.5 에도 같은 한도가 있다.
받은 이미지는 profile 아래에 파일로 남고, 첫 글 파트 끝에 `[Image attached at: <경로>]` 줄이 붙는다.

```text
"input": [
  {"role": "user", "content": [
    {"type": "text", "text": "<입력 글>"},
    {"type": "text", "text": "1번째 사진"},
    {"type": "image_url", "image_url": {"url": "data:image/jpeg;base64,..."}}
  ]}
]
```

| 무엇 | 동작 |
| --- | --- |
| 마지막이 아닌 `input` 항목 | 목록이면 글 파트만 이어 붙이고 이미지는 버린다([`_resolve_conversation_history`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_runs.py#L546)). 사진은 마지막 항목에만 넣는다 |
| 요청 본문 `conversation_history` | `str()` 로 바뀐다. 목록을 넣으면 base64 가 글로 모델에 간다. 쓰지 않는다 |
| 요청 본문 상한 | 10MB([`MAX_REQUEST_BYTES`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server.py#L186)). `Content-Length` 로 판정해 넘으면 413 이다 |
| provider 로 가는 모양 | Chat Completions 는 파트를 그대로 보낸다. Responses(codex 계열)는 `input_image` 로, Anthropic 은 base64 이미지 블록으로, Gemini native 는 `inlineData` 로 바꾼다 |
| 모델이 이미지를 받지 않는다 | 요청마다 그 모델의 vision 지원을 판정한다([`_lookup_supports_vision`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/image_routing.py#L454). config 재정의, models.dev 순서). 지원하지 않거나 판정하지 못하면 보조 vision 모델의 설명 글로 바꿔 보낸다(`vision_message_prep.py`) |
| 상류가 이미지를 거절한다 | 오류 문구로 알아보고 그 요청 사본에서 이미지를 뗀 뒤 다시 시도한다(`turn_recovery.py`). 너무 크다는 거절은 줄여 한 번 다시 시도한다. 구독 경로의 Claude 는 base64 가 5MB 를 넘는 이미지가 하나라도 있으면 요청 전체를 거절하는데, 여러 장일 때의 문구(`2 images exceed the API limit (5MB)`)는 알아보지 못해 줄이지 않고 같은 요청만 되풀이하다 실행이 실패한다(2026-12-25 로컬 실측). 그래서 `attachment_inspect` 가 처음부터 한도 안의 이미지를 돌려준다 |
| fallback provider 로 넘어갔다 | 위 판정이 넘어간 모델 기준으로 다시 돈다 |
| session 기록 | 이미지 파트는 `[screenshot]` 글로 저장된다([`_durable_content`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/session_rules/turns.py#L1399)) |
| 같은 턴의 도구 루프 | 모델을 다시 부를 때마다 사용자가 올린 이미지를 다시 보낸다. 요청에서 빼는 정책은 도구 결과 이미지에만 적용된다. 한 변이 2,000px 를 넘는 이미지가 있으면 20장, 없으면 100장, 또는 24MB 를 넘을 때 먼저 연 것부터 뺀다([`image_eviction_policy.py`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/image_eviction_policy.py)). 24MB 는 base64 글자 수이고 사용자가 올린 이미지도 함께 센다. 여러 장을 한꺼번에 빼므로, 장수로 넘칠 때 남는 가장 새 이미지는 적어도 4장이다. 원본을 많이 열면 앞에 연 사진이 뒤의 모델 호출에는 없을 수 있다 |
| 다음 실행 | 모델이 이미지를 받으면 남겨 둔 파일로 최근 이미지를 요청에 다시 붙인다([`image_replay.py`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/image_replay.py#L306)). `vision.replay_recent_images`(기본 3)장부터 그 두 배보다 하나 적은 장수까지이고 0 이면 끈다. 더 오래된 이미지와 파일이 지워진 이미지는 `[screenshot]` 글로 남는다 |
| 압축이 그 턴에 돈다 | 원본 파트가 기록에 남을 수 있다. 압축은 가장 최근 이미지 메시지 앞의 이미지를 "[Attached image — stripped after compression]" 으로 바꾼다 |
| API 오류 | 요청 본문과 base64 가 진단 파일에 남을 수 있다([본문 없는 요청 진단](#본문-없는-요청-진단)) |
| `pre_llm_call`, `post_llm_call` hook | `user_message` 로 목록을 그대로 받는다. 우리 plugin 은 두 hook 을 쓰지 않는다 |
| 사용량 | 이미지 토큰을 따로 나누지 않는다. provider 가 준 입력 토큰에 섞인다 |
| `detail` | Responses 만 옮기고 Anthropic, Gemini 는 무시한다. Control Plane 은 보내지 않는다. openai-codex 의 클라이언트는 `low` 를 지원하지 않는다며 막는다 |
| `http(s)` 이미지 주소 | Hermes 는 받아 provider 에 그대로 넘긴다(Responses 는 `input_image` 의 `image_url`). 그러나 openai-codex 쪽은 2026-06 에 공식 클라이언트가 이 경로를 막았다(openai/codex #29417, #29419). 백엔드가 주소를 받아 가는 경로는 느리고 권장하지 않는다고 적혀 있다. Control Plane 은 `data:` 만 보낸다 |
| 이미지 토큰 | `gpt-6.1-sol` 에서 화소 수에 거의 비례한다(약 850화소에 1토큰, 2026-10-09 측정). 긴 변 1600px 4:3 사진 한 장이 약 2,300 토큰이다. 모델은 32px 패치로 보고 `high`, `auto` 에서 패치 2,500개(긴 변 2048px)까지는 줄이지 않는다 |

Control Plane 이 이 모양으로 사진을 넣기로 한 결정은 [ADR-20261009 / native-image-input](../../../backend/docs/adr/ADR-20261009-native-image-input.md) 에 있다.

**가짜 Hermes 도 목록 `input` 을 받는다.** 마지막 항목의 첫 글 파트를 입력 글로 읽고, 이미지 파트를 그 앞의 이름표 글과 함께 따로 기억한다.

#### 운영에서 확인할 것

배포한 뒤 일반 turn에서 사진을 붙여 보내 본다. 실제 명령은 `fos-home-infra` 가 갖는다.

- 답이 사진 내용을 말하고, 그 실행의 도구 사건에 `vision_analyze` 가 없다
- 그 실행에 413 이나 `invalid_image_url` 같은 오류가 없다
- 다음 메시지에서 지난 사진을 물으면 매 turn 복원한 첨부 참조로 `attachment_inspect`를 자동 호출하고 현재 실행 권한으로 원본을 조회한다
- 11장 이상, 30장까지의 표본에서 앞 10장만 최초 입력에 들어가고 나머지는 모두 `attachment_inspect` 로 열며, 그 실행에 이미지 수 거절과 413 이 없고 `vision_analyze` 가 없다
- 사본 처리·대기 실패나 최종 예산 초과 표본에서는 최초 입력에 빠진 사진의 순번을 안내하고 `attachment_inspect`로 원본을 자동 조회한다. 원본도 읽지 못하면 판독 실패를 알린다
- 지난 사진 여러 장은 `attachment_inspect`로 한 장씩 조회한다. 큰 사진은 원본 `region`을 조회하고, 위치를 모르면 `overview=true`로 축소 전체 개요를 본 뒤 원본 영역을 고른다
- 원본 조회가 실패하거나 모델에 native 이미지가 전달되지 않으면 판독 실패를 알린다. 개요만 보고 작은 글자를 읽었다고 하거나 사용자에게 재업로드나 분할 전송을 요구하지 않는다

참조 복원과 조회 안내의 원본은 서로 다르다.

| 내용 | 원본 |
| --- | --- |
| 지난 사진의 참조를 되살리는 일 | [`AttachmentService.agentInput`](../../../backend/core/src/main/java/com/bifos/assistant/chat/attachment/application/AttachmentService.java) |
| 사진을 보는 방법을 알리는 안내 글 | DB 의 `photo-input` 지시문. 처음 글은 [`backend/core/src/main/resources/db/instructions/changes/photo-input/1.md`](../../../backend/core/src/main/resources/db/instructions/changes/photo-input/1.md) |

`vision_analyze` 사본 조회 안내는 `embedImages=false` 분기에만 남아 있다. 원본 조회 실패나 미지원 때 그 도구로 전환하는 조건은 아니다.
도구의 native 반환과 실패 처리는 [`attachment_inspect.py`](../../plugins/fos-ctx/attachment_inspect.py)가 갖는다.
실제 provider 수용과 여러 장의 비교 정확도는 위 운영 왕복으로 따로 검증해야 한다.

### 이미지 파일은 `vision_analyze` 로 본다

`read_file` 이 이미지 파일을 만나면 내용을 돌려주지 않고 `vision_analyze` 를 쓰라는 안내를 낸다([`operations.py`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/builtin/files/operations.py#L1286)).
Control Plane의 `embedImages=false`인 흐름 실행은 지난 메시지 사진을 이 도구로 원본 옆의 줄인 사본(`{첨부 번호}.small.jpg`)에서 읽고, 사본이 없으면 원본을 읽도록 안내한다.
일반 turn의 지난 사진은 앞 절처럼 `attachment_inspect`로 조회하며, 원본 조회 실패는 `vision_analyze`로 전환하는 조건이 아니다.

실행 공간(Docker)의 파일은 컨테이너 안에서 `head -c <50MB+1> < 경로 | base64` 로 읽는다([`image_source.py`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/image_source.py#L331)).
아래는 과거 `vision_analyze` 호출에서 관측한 잘림 기록이며, 현재 일반 turn의 원본 조회 결과를 검증한 기록은 아니다.
운영에서 3MB 를 넘는 사진이 가끔 "image file is truncated" 로 실패했다. Pillow 가 디코딩하다 바이트가 모자란 것이다.
어디서 잘리는지는 확인하지 못했다. 파이프의 종료 코드가 마지막 명령의 것이라 읽기 오류가 가려진다.
1.2MB에서 3MB 사이의 원본 여덟 장을 동시에 부른 호출이 모두 실패한 적도 있다.
150KB에서 400KB 사이의 사본 아홉 장을 동시에 부른 호출도 여덟 장이 실패했고(끝의 1바이트에서 67바이트를 처리하지 못했다는 오류), 차례로 부른 호출도 실패한 적이 있다.
로컬 Docker 에서 같은 명령을 같은 `DockerEnvironment.execute` 로 0.65MB에서 2.6MB 사이의 파일 여덟 장씩 동시에 640번 읽었을 때는(CPU 부하를 더한 경우 포함) 잘림이 없었다.
끝의 몇 바이트를 잃는 증상이라 Hermes 의 출력 수집, 운영의 Docker 중계, Docker exec 가운데 어느 층인지 따로 조사한다.
현재 일반 turn은 이번 메시지의 앞 10장 가운데 사본 처리에 성공하고 바이트 예산에 들어가는 사진만 최초 입력에 넣는다.
누락 사진과 지난 사진은 `attachment_inspect`로 조회하도록 안내하며, 실제 자동 호출과 판독 품질은 앞 절의 운영 확인 대상이다.
`vision_analyze` 사본 조회 안내는 `embedImages=false`인 흐름 실행에 한정한다.

### 모델은 실행마다 정한다

`POST /v1/runs` 는 요청 본문의 `provider` 와 `model` 을 그 실행에만 적용한다.
profile 의 `config.yaml` 이 정한 것은 기본값일 뿐이다.

**둘을 함께 보내야 한다.**
`provider` 만 주고 `model` 을 빼면 Hermes 가 config 의 모델 문자열을 새 provider 에 그대로
넘겨 `No LLM provider configured` 로 끝난다.

provider 해석이 실패하면 이전 provider 가 남고 모델만 요청 값으로 바뀌는 중간 상태가 된다.
그 상태에서 오는 404 는 provider 가 아니라 모델을 찾지 못한 것이다.

**둘 다 보내지 않으면 그 profile 의 기본값으로 돈다.** 기본값은 `config.yaml` 의 `model.provider` 와 `model.default` 다.
Control Plane 은 두 칸을 늘 채워 보낸다. 비운 실행은 `HttpHermesRunsClient` 가 제출 전에 거절한다. 까닭은 아래 "기본 제공자가 먼저 준비된다" 에 있다.

**reasoning effort 는 `model_options` 로 그 실행에만 준다.**
본문의 `model_options: {"reasoning": {"effort": "<값>"}}` 을 받는다. 옛 형식 `model_options.reasoning_effort` 도 받는다.
두 칸이 다 있으면 옛 형식이 앞선다. `reasoning.enabled` 의 참거짓도 읽는다.
받는 값은 `none`, `minimal`, `low`, `medium`, `high`, `xhigh`, `max`, `ultra`, `persistent` 다. 모르는 값은 오류 없이 버리고 기본값으로 돈다.
모델이 받지 않는 값은 그 provider 의 값으로 맞춘다. 맞추는 규칙은 provider 와 모델마다 다르고 Hermes 가 갖는다.
`model_options` 를 보내지 않으면 그 모델에 정해 둔 설정값을 쓴다. 이것이 "미지정" 이다.

| 보낸 값 | 상류가 해석하는 것 |
| --- | --- |
| 없음(`model_options` 없음, `effort` 없음, 모르는 값) | `reasoning_config` 가 비어 그 모델의 profile 설정값으로 돈다 |
| `none` | `{"enabled": false}`. 이 실행에서 reasoning 을 끈다. 미지정과 다른 의도다 |
| `minimal` 부터 `max` | `{"enabled": true, "effort": "<값>"}` 을 전달한다. provider 가 받지 않는 값은 더 약한 쪽의 가까운 값으로 줄이고, 약한 값이 없으면 가장 약한 값으로 맞춘다 |

`none` 을 받아도 모든 route 가 reasoning 을 끌 수 있는 것은 아니다. 끌 수 없는 provider 는 그 값을 줄이거나 빼고, 오류로 알리지 않는다.
요청이 받아들여졌는지와 provider 가 실제로 무엇을 받았는지는 응답에서 알 수 없다.

근거는 [`_request_reasoning_config`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_request_options.py#L13) 와 [`clamp_effort`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/reasoning_effort.py#L219) 다. 실제 Runs API 왕복으로 확인하지는 않았다.

### 기본 제공자가 먼저 준비된다

순서는 소스로, 아래 요약과 보조 호출은 v0.23.5 에서 외부망을 끊은 컨테이너의 실측으로 확인했다.

**Hermes 는 요청의 `provider` 보다 설정의 기본 제공자를 먼저 준비한다.** [`_run_sync_scoped`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run_turn_runner.py#L1610) 가 `_resolve_session_agent_runtime`(기본 제공자)을 부른 뒤 `prepare_api_runtime`(요청 제공자)을 부른다.
기본 제공자의 한도가 찼거나 토큰이 없으면 앞 단계에서 끝난다. 다른 제공자를 고른 실행도 모델을 부르지 못하고 실패한다.
요청 제공자를 준비하지 못하면 실패로 끝나고 다른 제공자로 넘어가지 않는다.

이 순서를 바꾸는 설정은 없고, `PATCH /api/sessions/{id}` 는 모델을 받지 않는다.
그래서 기본 제공자 자리에 준비가 실패하지 않는 이름만 있는 제공자 `fos-unselected` 를 둔다. 값은 `hermes/profile-template/config.yaml.template` 이 갖는다.

| 설정 | 까닭 |
| --- | --- |
| `model.provider`, `model.default` 가 `fos-unselected` | 준비가 실패하지 않아 요청 제공자까지 간다 |
| `providers.fos-unselected.base_url` 이 듣는 곳 없는 주소 | 요청이 잘못 나가도 다른 모델이 답하지 않는다. 제공자를 비운 실행은 실패로 끝나지 않고 다시 시도하기만 하므로 Control Plane 이 먼저 거절한다 |
| `providers.fos-unselected.models.fos-unselected.context_length` 가 100000000 | Hermes 는 답하기 전에 대화가 **기본 모델** 문맥의 85% 를 넘으면 **기본 제공자** 로 요약을 부른다([`run_turn_hygiene.py`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run_turn_hygiene.py#L150)). 이름만 있는 제공자로 가면 요약이 실패하는데도 앞 내용이 줄어든다. 도달할 수 없는 값으로 막는다. `model.context_length` 에 적은 값은 읽히지 않는다 |
| `compression.hygiene_hard_message_limit` 가 100000000 | 같은 요약을 메시지 수로도 건다 |
| `compression.abort_on_summary_failure` 가 `true` | 고른 모델의 요약이 실패하면 앞 내용을 버리고 성공하는 대신 실행을 실패로 남긴다. 대화는 줄지 않고 다음 메시지에서 다시 요약한다 |

대화의 요약은 고른 모델이 자기 문맥 한도에 맞춰 한다. 512K 보다 작은 모델은 75%, 그 이상은 50% 에서 시작한다([`_effective_threshold_percent`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/context_compressor.py#L864)).
실제 Claude(문맥 200,000 토큰인 Haiku 4.5)로 확인했다. 여러 번 말한 대화는 150,000 토큰에서 미리 요약했다. 약 219,000 토큰을 한 번에 보내 거절당한 실행은 3번 모두 요약한 뒤 답했고 앞에서 말한 사실을 기억했다.
요약할 앞부분이 없을 만큼 메시지 하나가 크면 실패로 남는다.

그 밖의 보조 호출은 기본 제공자를 쓰지 않는다. 제목 만들기와 하위 위임은 고른 제공자로 갔고(실측), 웹 본문 읽기는 모델을 부르지 않는다(`tools/web_tools_truncate.py`, 소스 확인).
사진도 고른 제공자로 갔다. Claude 의 사진 지원 판정은 기본 제공자를 바꿔도 같았고, ChatGPT 와 Grok 은 외부망이 없어 판정을 확인하지 못했다.

`hermes/tests/live/unselected_provider/run.py` 가 실제 gateway 로 이 절을 확인한다. 이름만 있는 제공자로 나간 모델 요청이 하나라도 있으면 실패한다.

### 조회 응답의 `model` 은 실제로 돈 모델이 아니다

**`GET /v1/runs/{run_id}` 의 `model` 은 우리가 보낸 값을 되돌려 줄 뿐이다.**
Hermes 안에서 다른 모델로 넘어가도 이 값은 바뀌지 않는다.

실제로 돈 모델은 `GET /api/sessions/{session_id}` 의 `session.model` 이 담는다. fallback 으로 넘어간 뒤의 모델까지 들어 있다.
응답은 행을 `{"object": "hermes.session", "session": {...}}` 로 감싸고 provider 칸은 없다. provider 는 Hermes 저장소에만 남는다(["자식 session 의 provider 는 저장소에만 있다"](delegation.md#자식-session-의-provider-는-저장소에만-있다)).

**실행의 `runtime` 도 보통은 실제로 돈 값을 주지 않는다.** session 대기열 경로는 요청이 모델 잠금을 확정했을 때만 provider 와 모델을 채운다([`_settle_api_runtime_lock`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run_turn_runner.py#L180)).
그 밖에는 `provider`, `model` 이 빈 문자열이고 `route_source` 와 요청 값인 `requested` 만 있다.

Control Plane 은 같은 실행의 조회와 종료 사건에서 `runtime` 을 읽는다. 공백은 없는 값으로 본다.
정산에는 조회의 모델과 제공자를 우선하고 빈 칸은 종료 사건에서 채운다. 둘 다 온전한 짝을 줘도 서로 다르면 조회값을 남기고 미확인으로 둔다.
한 응답에 두 값이 모두 있고 다른 응답과 겹치는 값이 일치해야 실제 사용한 짝으로 확인한다.

실행에서 확인하지 못하면 세션을 읽고 남은 빈 칸만 세션, 요청 순으로 채운다. 세션이 온전한 짝을 주고 실행 근거와 모순이 없으면 확인할 수 있다.
서로 다른 응답에서 하나씩 모은 값이나 요청값으로 채운 짝은 미확인이다. 앞서 확인한 모순도 지우지 않는다.
실패하거나 취소했을 때 전체 사용량이 비었거나 0이면 이전 세션을 읽지 않는다.
개별 호출이 뒤늦게 올 수 있으므로 실행에서 얻은 값은 정산에 남기고 빈 칸만 요청값으로 채운다. 이때도 미확인인 짝은 확정하지 않는다.

`/v1/capabilities` 와 `/v1/models` 도 실제로 쓴 provider 모델을 주지 않는다.
실제 모델을 알아야 하면 `/api/model/options` 가 그 profile 의 것을 답한다.

### `/api/model/options` 는 provider 와 모델 목록을 함께 준다

응답의 모양은 아래와 같다.

```text
{
  "provider": "<지금 provider>",
  "model": "<지금 모델>",
  "providers": [
    {
      "slug": "<provider>", "name": "<표시 이름>",
      "is_current": true, "is_user_defined": false,
      "authenticated": true, "source": "hermes",
      "models": ["<모델>", ...], "total_models": <정수>,
      "capabilities": {"<모델>": {"fast": true, "reasoning": true}},
      "featured_models": []
    },
    {
      "slug": "<설정하지 않은 provider>", "authenticated": false, "source": "canonical",
      "models": [], "total_models": 0,
      "auth_type": "api_key", "key_env": "<환경 변수 이름>", "warning": "<설정 안내>"
    }
  ]
}
```

| 칸 | 뜻 |
| --- | --- |
| `provider`, `model` | 그 profile 의 기본값. `config.yaml` 의 `model.provider` 와 `model.default` 다. `provider` 는 빠질 수 있다 |
| `providers[].slug` | 실행 요청의 `provider` 에 넣는 값 |
| `providers[].authenticated` | Hermes 가 목록을 만들면서 그 provider 를 쓸 수 있다고 판정했는가. 외부 프로세스 provider 는 실행 파일 존재만으로 참일 수 있다 |
| `providers[].models` | 그 provider 로 고를 수 있는 모델 |
| `providers[].is_current` | 기본 provider 인가 |
| `providers[].capabilities.<모델>.reasoning` | 그 모델이 reasoning 을 받는가. 상류 카탈로그가 모르면 상류가 `true` 로 채운다. 그래서 `true` 는 지원이 검증됐다는 뜻이 아니다. 칸이 없을 수도 있다 |
| `providers[].capabilities.<모델>.can_disable_reasoning` | reasoning 을 끌 수 있는가. 모델 카탈로그를 주는 aggregator provider(`nous`, `openrouter`)의 모델에만 있다. 다른 provider 는 칸이 없다 |
| `providers[].capabilities.<모델>.reasoning_efforts` | 받는 effort 수준. 모델이 스스로 선언했을 때만 있다 |

선언이 없는 모델의 effort 수준은 알려 주지 않는다. 그래서 `minimal` 을 받는 모델인지 늘 알 수 있는 것은 아니다([`_apply_capabilities`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/inventory.py#L735)).

**설정하지 않은 provider 도 목록에 나온다.**
API server 는 목록을 만들 때 Hermes 가 아는 provider 가운데 빠진 것을 빈 행으로 채운다.
그 행은 `authenticated: false`, `models: []` 이다.
목록에 있다고 부를 수 있는 것은 아니므로 `authenticated` 가 참인 행만 골라야 한다.
Claude 구독 provider 플러그인이 남아 있으면 실행 파일만으로 `authenticated: true` 를 내보낸다. 토큰이 없는 profile 로 실제 실행을 요청하면 플러그인의 로그인 격리가 CLI 에 대화 요청을 보내기 전에 거절한다. 플러그인을 지우면 해당 provider 는 목록에서 빠진다.

`key_env` 는 환경 변수 이름이지 값이 아니다.
`pricing`, `free_tier`, `unavailable_models` 는 provider 에 따라 붙을 수 있다.

목록은 그 profile 의 `config.yaml` 에서 온다.
`model` 절, `providers`, 이전 형식의 `custom_providers`, `model_catalog.excluded_providers` 를 읽는다.
`fallback_providers` 는 목록에 영향을 주지 않는다.
쿼리는 `refresh` 하나만 읽는다.

**`refresh` 가 없으면 디스크 캐시만 읽고, 캐시가 없거나 자격 증명이 바뀌었으면 고정 대체 목록이 나온다.**
`refresh=false`(기본)는 [`build_model_options_payload`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/inventory.py#L266) 가 provider 별 디스크 캐시만 읽는다.
같은 자격 증명의 줄은 오래돼도 그대로 주고 뒤에서 데운다. 줄이 없거나 자격 증명 지문이 다르면 빈 목록을 돌려 호출자가 고정 목록을 낸다. Codex 는 `DEFAULT_CODEX_MODELS` 다.
그래서 자격 증명이 바뀐 직후(토큰 갱신 등) 첫 요청 하나가 대체 목록을 받을 수 있다. 그 요청이 뒤에서 캐시를 다시 채우므로 다음 요청은 정상이다.
`refresh=true` 는 "Refresh Models" 와 같다. 실제 조회를 기다리고 provider 별 디스크 캐시를 비워 다시 채우며, custom provider 와 가격도 다시 읽어 느리다(Codex 조회만 timeout 10초).
Control Plane 은 목록 불일치로 다시 읽을 때만 `refresh=true` 를 보내고 읽기 timeout 을 30초로 둔다. 평소 읽기에는 보내지 않는다.
Control Plane 이 메모리에 든 목록과 새로 읽기 간격은 권한을 확인한 요청이 들고 온 같은 에이전트, 주인, profile, API 주소의 범위에서만 재사용한다. 주소나 범위가 바뀌거나 Control Plane 이 자격 증명 반영 뒤 무효화하면 이전 범위를 버리고 진행 중이었던 응답도 새 범위에 저장하지 않는다.
이는 캐시 범위 구분이며 현재 DB 행의 재검증이나 주소 변경 후 옛 요청의 취소가 아니다. 주소 변경 전에 에이전트를 읽은 지연 요청은 옛 주소를 조회할 수 있고, 새 주소의 요청이 그 응답을 캐시에서 재사용하지 않는다.
상류 응답에는 실제 계정과 그 경로의 조회 출처가 없으므로 Control Plane 에서 알지 못한 계정 교체나 토큰 갱신은 목록만으로 판정할 수 없다. 현재 목록이 실제 계정 조회로 검증됐거나 계정이 특정 모델을 쓸 수 없다고 단정하지 않는다.

**Codex 의 목록은 실제 조회가 실패하면 고정된 대체 목록으로 바뀐다.**
[`get_codex_model_ids`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/codex_models.py#L207) 는 실제 목록 조회(timeout 10초)가 실패하거나 빈 답이면 `DEFAULT_CODEX_MODELS` 를 바탕으로 만든 목록을 돌려준다. 디스크에 앞서 조회한 목록이 있으면 대체 목록이 그것을 덮지 않는다.
대체 목록에는 최근 추가된 모델과 계정 조회가 있어야 하는 모델(gpt-6.2 계열 등)이 빠진다.
응답에는 이것이 대체 목록이라는 표시가 없어 한 번의 응답만으로는 구분할 수 없다.
같은 profile 의 목록이 몇십 분 사이에 모델 하나 적은 목록이었다가 정상으로 돌아오는 것이 그 모습이다.
그래서 Control Plane 은 목록에 없다는 사실만으로 실행을 막지 않는다. 정책은 [model-usage](../../../docs/features/admin/model-usage/flow.md) 의 "실행 때 목록 대조 정책" 이 갖는다.

gpt-6.2 계열에는 `low` 부터 `max` 까지 그대로 보낸다. 받지 않는 `none` 과 `minimal` 은 `low` 로 맞춘다([`codex_supported_efforts`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/reasoning_effort.py#L191)).

다른 경로는 이 목록을 대신하지 못한다.
`/v1/models` 는 profile 이름만 준다.
대시보드의 `/api/providers/custom-endpoints` 는 사용자가 더한 endpoint 만 준다.
둘 다 provider 별 모델 목록이 아니다.

### 소진은 본문으로만 알 수 있다

HTTP 상태로는 판정하지 못한다. 제출은 늘 202 이고 조회는 늘 200 이다.

| 상황 | 무엇이 오나 |
| --- | --- |
| 그 provider 의 계정이 전부 막힘 | `status` 가 `failed`, 종료 사건의 `error` 가 `⚠️ Provider authentication failed:` 로 시작 |
| 그 provider 의 사용 한도가 차서 모델을 부르지 못함 | `status` 가 `failed` 이고 조회에는 `error` 칸이 없다. 종료 사건 `run.failed` 의 `error` 에 `quota exhausted (429)` 가 든다. ChatGPT 구독에서 확인했다. Control Plane 은 이 글을 `MODEL_QUOTA_EXHAUSTED` 로 남긴다 |
| 모델 이름이 그 provider 에 없음 | `HTTP 404` 로 시작하는 상류 본문 |
| 잔액 부족 | `HTTP 402` 로 시작하는 상류 본문 |

**앞 두 줄의 글만 판정 근거로 쓴다.** Hermes 가 스스로 적는 고정 문자열이다.
나머지는 상류 provider 가 보낸 것이라 문구가 바뀔 수 있다.

**한 provider 안에서 계정을 돌려 쓰는 것은 Hermes 가 한다.**
`hermes auth` 가 provider 마다 credential 을 여럿 두고 막힌 것과 남은 시간을 기억한다.
그래서 위 글이 오는 시점은 **그 provider 의 계정이 전부 막혔을 때**다.
Control Plane 은 그 위층만 맡는다. credential 을 다루는 코드를 우리가 갖지 않는다.

소진 상태를 HTTP 로 읽는 경로는 없다. `hermes auth list` 는 정확히 알지만 CLI 뿐이다.

### 모델을 바꿔 이어도 맥락이 남는다

같은 `session_id` 로 모델만 바꿔 이어 보내면 앞 turn 의 내용이 그대로 간다.
도구 호출이 있던 turn 이 섞여도 `tool_calls` 와 `tool_call_id` 가 복원된다.
시스템 프롬프트만 새 모델 기준으로 다시 만든다.

깨질 수 있는 자리는 도구 호출 형식이 아니라 Responses 계열의 암호화된 reasoning 조각이다.
Responses 에서 일반 OpenAI 호환 provider 로 갈 때는 그 조각을 빼므로 문제가 없다.
Responses 계열끼리 오갈 때는 발급한 곳이 다른 조각을 뺀다. 표시가 없는 옛 조각 때문에 400 이 나면 조각을 빼고 다시 시도한다.

### 실행 이벤트가 실제로 오는 형태

소스와 공유 wire 검사로 확인한다. 모든 사건에 `run_id`, 초 단위 `timestamp`, 순번 `seq` 가 붙는다.

**사건 이름은 `type` 이 아니라 `event` 다.** 중계하는 쪽이 `type` 을 읽으면 아무것도 받지 못한다.

| `event` | 함께 오는 칸 |
| --- | --- |
| `message.delta` | `delta` 에 답의 조각 |
| `message.interim` | `text`, `already_streamed`. 중간 안내이며 실행은 이어 간다 |
| `tool.started` | `tool` 에 도구 이름, `preview` 에 주요 인자 하나의 값. 아래 "붙은 플러그인 서버의 도구 사건" 을 본다 |
| `tool.completed` | `tool`, `duration` 초, `error` 참거짓, `preview` 에 결과 |
| `subagent.start`, `subagent.complete` | ["자식 토큰을 SSE 로 받을 수 있다"](delegation.md#자식-토큰을-sse-로-받을-수-있다) 의 식별자와 작업, 사용량 필드 |
| `reasoning.available` | `text` 에 그때까지의 답 전체 |
| `approval.request`, `clarify.request` | `kind`, `prompt_id`, `choices` 등 대기 중인 물음의 칸. 조회의 `pending_controls` 와 같은 물음이다 |
| `approval.settled`, `clarify.settled` | 물음이 정리됐다 |
| `run.steered` | `accepted=true` |
| `run.completed` | `output`, `usage`, `runtime`, `completed`, `partial`, `interrupted` |
| `run.failed`, `run.cancelled` | 끝 |
| `run.interrupted` | `error`. `ChatRunEvents` 는 이것도 끝 사건으로 본다 |

모든 `/v1/runs` 가 지나는 session 대기열 경로는 아래와 같다. 앞의 표에는 이 경로가 보내지 않는 사건도 있다. 개별 사건의 미수신 여부까지 운영에서 확인한 결과는 아직 없다.

- `message.interim`, `reasoning.available`, `subagent.start`, `subagent.complete` 가 오지 않는다. [`_execute_run`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server_runs.py#L1176) 이 답 조각과 도구 시작, 완료, 승인과 되묻기 sink 만 등록한다. Control Plane 은 오는 사건만 그린다(스펙 DECISION2)
- 안내가 오지 않으면 맡긴 실행의 `progress_line`([`backend/docs/data-schema.md`](../../../backend/docs/data-schema.md))이 비고, 맡긴 일 카드는 마지막 도구 사건으로 정한 문구로 보인다
- `tool.started`, `tool.completed` 에 `tool_call_id` 가 붙고 `tool.completed` 의 `duration` 은 늘 0, `preview` 는 늘 빈 문자열이다. Control Plane 은 0 이면 같은 `tool_call_id` 의 시작, 완료 `timestamp` 차이로 걸린 시간을 채우고, 그래도 없으면 모름으로 둔다([실행 기록](../../../docs/features/agent/execution/flow.md) 의 "도구의 걸린 시간과 실패 원인")
- 대기 중 gateway 가 물러나면 끝이 아닌 `run.queued` 가 온다. 아는 사건 목록 밖이라 건너뛴다
- gateway 가 정상 종료로 내려가면 도는 실행에 `run.interrupted` 가 오고 `pending_steer` 와 `runtime` 은 빠진다
- 실행 조회와 `run.completed` 의 `usage` 는 `input_tokens`, `output_tokens`, `total_tokens` 셋뿐이고 캐시 칸(`cache_read_tokens`, `cache_write_tokens`)이 없다. 이 경로는 턴 앞뒤의 session 누적 입력, 출력 토큰 차이로만 사용량을 만든다([`run_turn_runner.py`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run_turn_runner.py#L1375)). Hermes 는 호출마다 캐시 읽기를 따로 세지만(`agent/turn_usage.py`) 이 응답에는 넣지 않는다. 중지한 실행은 `run.cancelled` 에 `usage` 가 없지만 실행 조회는 중지 전에 끝난 호출의 `usage` 를 준다(v1.0.8 에서 3번 중지해 확인). 그래서 이 응답만으로는 실행 기록의 `cached_input_tokens` 를 채울 수 없다. 캐시 읽기는 fos-ctx 의 `post_api_request` hook 이 호출마다 모델 왕복으로 보내고, 왕복으로 금액을 센 실행만 이 칸이 찬다([ADR-20261224 / cost-settlement](../../../backend/docs/adr/ADR-20261224-cost-settlement.md)).
- 지침(`instructions`)은 system 메시지 끝에 붙고(`ephemeral_system_prompt`) 대화 기록이 그 뒤에 온다(`agent/turn_context.py`). 지침이 turn 마다 바뀌면 대화 기록 전체가 prompt cache 를 벗어난다. turn 마다 바뀌는 글은 지침이 아니라 입력에 둔다(기억 흐름의 [질문과 관련된 기억 구역](../../../docs/features/memory/memory/flow.md#질문과-관련된-기억-구역))
- 도구를 부르기 전에 모델이 쓰는 글은 Codex 계열(`codex_responses`)이면 `commentary` 로 나와 중간 안내 경로로만 간다([`_on_text_delta`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/codex_runtime.py#L1097)). 위에 적었듯 이 경로는 중간 안내를 보내지 않으므로 그 글은 `message.delta` 로도 오지 않는다. chat completions 로 도는 모델은 도구 앞 글이 `message.delta` 로 흐르지만 최종 `output` 에는 들지 않는다

`data:` 줄의 JSON 안에 `event` 가 들어 있다. SSE 의 `event:` 줄로 오지 않는다.
첫 줄로 `: open`, 10초마다 `: keepalive` 주석이 온다. `Last-Event-ID` 로 이어 받을 수 있고, 보관 한도를 넘어 빠진 사건이 있으면 `replay.truncated` 가 온다. Control Plane 은 이어 받기를 쓰지 않는다.
Hermes 는 구독자의 대기열이 넘치거나 쓰기가 5초를 넘기면 `: stream closed` 와 끝 사건 없이 연결을 닫는다. Control Plane 은 정상 EOF 로 읽고 조회로 최종 답만 받는다. 그 뒤의 사건은 남지 않고, 다른 실패와 구분할 단서는 사건 관측이 끝나지 않았다는 플래그뿐이다.

**`message.interim` 을 읽는 규칙.** 지금 실행 경로에서는 오지 않지만, 오면 아래대로 읽는다.
`already_streamed=true` 는 안내 전체가 delta 로 왔다는 뜻이 아니다. 공백을 정규화한 안내가 흘린 글로 시작하기만 해도 참이다([`_interim_content_was_streamed`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/stream_delivery.py#L246)).
그래서 Control Plane 은 이 값만으로 안내를 버리지 않는다. 직전 구간에서 출처를 확인한 길이만 `streamedPrefixLength` 로 기존 채팅 SSE 에 넣고 안내 전체를 `interim` 으로 보낸다. 가리기 전에 길이를 확인하고, 원문을 별도 칸에 넣지 않는다. 값이 없거나 boolean 이 아니면 본문을 다시 분류하지 않는다.
`timestamp` 는 고유 번호가 아니므로 정규화한 원문과 함께 대조해 실행 안에서 `interimId` 를 붙인다. `timestamp` 가 없으면 원문만으로 재수신을 구분한다. 밖으로 보내는 번호에는 원문과 시각을 넣지 않는다.
도구 시작과 앞 안내가 구간의 경계다. 최종 `output` 과 중지 결과의 `output` 은 출처를 추정해 바꾸지 않는다.

**가짜 Hermes 를 이 형태로 맞춰 둔다.**
어긋나면 테스트는 통과하는데 운영에서 조각이 흐르지 않는다.

#### 버전별 공유 wire와 가짜 사건

버전의 원본은 `hermes/tests/hermes_contract.py`의 `HERMES_VERSION` 하나다.
계약 CI는 이 값을 읽어 상류 소스를 받고, TS의 `test/e2e/fake-hermes/wire.ts`는 같은 파일을 직접 읽는다.
Java 검사는 Gradle의 `processTestResources`가 복사한 원본을 `HermesWire`로 읽는다.
버전을 다른 곳에 상수로 옮겨 쓰지 않는다.

공유 합성 SSE는 `backend/core/src/testFixtures/resources/hermes/<version>/`에 둔다.
`events.sse`는 사건별 기본 칸, `message-interim.sse`는 안내와 답 조각의 흐름,
`unknown.sse`는 미지 사건과 칸 및 SSE 메타데이터를 건너뛰는 검사를 갖는다.
실제 실행 녹화와 운영 본문은 넣지 않는다. 없는 버전이나 사건 표본을 고르면 TS 대역이 바로 실패한다.

`eventEnvelope` 하나가 상류가 늘 붙이는 고정 칸에만 표본의 기본값을 쓰고 시나리오의 값을 합쳐
요청한 실행의 `run_id`와 초 단위 `timestamp`를 붙인다.
대본의 시각은 중간 안내 중복 검사 때문에 보존하되 실행 번호는 현재 실행으로 바꾼다.
`run.completed`에는 그 실행의 `output`과 `usage`, `runtime`을 넣고 `tool.completed`에는 `preview`를 넣는다.
답 조각과 안내 본문, 도구 이름이 빠지면 실패한다.
자식의 목표와 모델, 토큰과 결과 본문은 기본값으로 만들지 않는다.
자식의 식별자와 session 번호는 실제로 그 자식을 만드는 시나리오에서 준다.
상류 callback도 값이 없는 자식 칸을 생략하므로 공통 표본이 가짜 자식 session을 만들지 않는다.

기준 버전의 `api_server_runs.py`에서 `_make_run_event_callback`은
`tool.failed`와 `tool.progress`를 SSE로 내보내지 않는다.
실패한 도구는 `tool.completed.error=true`로 온다.
이 두 이름을 현재 버전 사건으로 만들지 않고 미지 사건 표본에 넣어 호환성을 확인한다.
`reasoning.available`, `approval.request`, `approval.responded`, `run.interrupted`는
공유 표본으로 대본에 넣어 재현할 수 있다. 승인 HTTP 경로 전체를 구현한 것은 아니다.
승인 요청에는 가린 표시 문구와 `why`, `effect` 가 오고, 파일 변경 미리보기나 실행 환경 설명은 해당하는 요청에만 붙는다. 기존 승인 선택지와 응답 경로는 유지된다.

Java HTTP parser 검사는 이 공유 표본부터 쓴다.
각자의 HTTP 상태·timeout·요청 본문을 보는 다른 stub은 그대로 두어 검사 목적을 보존한다.
파서는 알려진 사건만 소비자에게 넘기고 모르는 JSON 칸과 `id:`, `event:`, 주석 줄을 건너뛴다.
이 검사는 `seq`, `: open`, `replay.truncated`가 끼어도 다음 답 조각을 읽는다는 뜻이며,
`Last-Event-ID` 재연결이나 실제 재생 기능을 구현하지 않는다.

#### 붙은 플러그인 서버의 도구 사건

붙은 플러그인 서버의 MCP 도구도 내장 도구와 같은 길로 사건을 보낸다.
도구 종류에 따라 다르게 보내는 곳은 없다.

| 칸 | 값 |
| --- | --- |
| `tool` | 등록 이름 `mcp__<서버>__<도구>`. 줄이는 규칙은 [`hermes/docs/contract/tool-hooks.md`](tool-hooks.md#mcp-도구의-등록-이름) 의 "MCP 도구의 등록 이름" 이 갖는다 |
| `tool.started` 의 `preview` | 주요 인자 하나의 값. 도구마다 정한 인자가 있고, 모르는 도구는 `query`, `text`, `command`, `path`, `name`, `prompt`, `code`, `goal` 중 처음 있는 인자다. 그것이 없으면 빈 문자열이다. `browser_type` 과 `browser_exec` 말고는 비밀값을 가리지 않고 `tool_preview_length` 로만 자른다([`build_tool_preview`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/display.py#L494)) |
| `tool.completed` 의 `preview` | 빈 문자열. 이 경로가 결과를 넘기지 않는다 |
| 모든 사건의 `run_id`, `timestamp` | 있다 |
| 정책 hook 이 막은 호출 | 시작도 완료도 오지 않는다. Control Plane 이 막은 호출은 Control Plane 이 대신 줄을 넣는다([실행 추적의 막힌 도구 호출](../../../docs/features/agent/run-trace/flow.md#막힌-도구-호출)) |

외부 서비스의 글이 실행 기록과 화면에 남지 않게 Control Plane 이 붙은 서버의 도구 내용을 통째로 가린다([ADR-20261204 / connector-binding](../../../connectors/docs/adr/ADR-20261204-connector-binding.md)).
도구 이름, 걸린 시간, 실패 여부만 남는다.

**사건은 우리가 `GET /v1/runs/{run_id}/events` 를 열어야 받는다.**
Hermes 는 도구를 실행했다는 로그를 남기지만 사건 스트림은 구독자가 있을 때만 읽힌다.
Control Plane 은 한 번에 받는 경로에서도 스트림을 연다([ADR-013](../../../backend/docs/adr/ADR-013-실행-사건은-우리-모델로-정규화해-저장한다.md)).

가짜 Hermes 는 허용된 플러그인 도구 호출을 위 모양(`run_id`, `timestamp`, 시작의 인자 `preview`, 완료의 결과 `preview`)으로 흘린다. 완료의 `preview` 는 실제 Hermes 와 다르다. 실제로는 빈 문자열이라, 이 값에 기대는 동작은 가짜 Hermes 테스트를 통과해도 운영에서 돌지 않는다.

### 마지막 답의 비밀값을 가린다

Hermes 는 모델의 마지막 답을 저장하고 돌려주기 전에 `"password": 4` 처럼 비밀값 이름이 붙은 JSON 값을 숫자여도 `"***"` 로 바꾼다([`_assistant_content_for_storage`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/chat_completion_helpers.py#L1568)). 모델이 JSON 으로 답하는 칸에는 `password`, `secret`, `token` 같은 이름을 쓰지 않는다. 도구 인자와 도구 결과의 칸은 이름으로 가리지 않는다. `hermes/tests/contract/test_answer_redaction_contract.py` 와 백엔드의 `ModelAnswerFieldNamesTest` 가 지킨다.

### session 을 지우는 경로

API server 가 `DELETE /api/sessions/{session_id}` 를 연다([`_handle_delete_session`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server.py#L2604)).
`/p/<profile>/` 접두로 부르면 그 profile 의 `state.db` 에서 지운다.

| 무엇 | 동작 |
| --- | --- |
| 응답 | 200 `{"object": "hermes.session.deleted", "id": ..., "deleted": true}`. 모르는 session 은 404 `session_not_found`, turn 이 도는 session 은 409 `session_active_turn` 이다 |
| 함께 지우는 것 | 메시지와 위임으로 만든 자식 session(`delegate_task`)을 한 쓰기 트랜잭션에서 지운다([`delete_session`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/persistence/sqlite/conversation/_store/sessions.py#L1716)). 이어서 `sessions/` 아래 기록 파일과 요청 덤프([`remove_session_files`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/session_retention.py#L61)), 다른 session 이 쓰지 않는 이미지 파일을 지운다 |
| 남는 것 | 압축과 분기로 이어진 자식 session 은 지우지 않고 부모 칸만 비운다. 파일을 지우다 난 오류는 알리지 않는다 |
| 인증 | 그 profile 의 key 를 `Authorization: Bearer` 로 보낸다. 실행 경로와 같다 |

Control Plane 은 지운 대화를 정리할 때 이 경로를 부른다. 근거는 [ADR-20261008 / conversation-purge](../../../backend/docs/adr/ADR-20261008-conversation-purge.md) 에 있다.
로그인 판단 실행(in-chat-login 설계 "PR8 판단 호출")은 이 경로 뒤에 `dashboard-profile-api` 의 `DELETE /api/profiles/<이름>/sessions/<session id>/files` 로 기록 파일과 요청 덤프를 한 번 더 지운다. 파일 이름은 Hermes 소스의 session 정리(`session_retention.remove_session_files`)가 지우는 이름과 같다.

## 본문 없는 요청 진단

운영 Hermes 는 모델 호출이 오류로 끝나면 요청 전체를 `request_dump_*.json` 진단 파일로 남긴다. 본문과 첨부가 남을 수 있다.
비밀값은 [기본 writer](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/agent_runtime_helpers.py#L1069) 가 파일에 쓰기 전에 가린다. 전체 dump 를 끄는 공식 설정은 아직 없다.
이 writer 를 본문 없는 writer 로 바꿔 끼우던 addon 은 운영에 연결하지 않은 채 2026-12-02 에 지웠다. 그 addon 의 설정은 기동할 때 profile 하나를 정하는데 gateway 는 한 프로세스가 모든 profile 을 처리해, 그대로 연결하면 default 가 아닌 profile 의 turn 이 실패한다. 그래서 진단 파일에 본문이 남는 위험을 감수한다.
공식 설정이 생기는지는 [#518](https://github.com/jon890/fos-assistant/issues/518) 이 추적하고, 생기면 운영 profile 에 적용한다.
