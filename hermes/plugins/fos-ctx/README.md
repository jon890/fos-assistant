# fos-ctx plugin

profile 에 설치하는 plugin 이다. MCP 호출에 실행 맥락을 서명해 붙이고, 하위 에이전트 session 을 Control Plane 에 등록하고, 플러그인 도구 호출을 Control Plane 에 묻는다.
설치와 운영 값은 [`hermes/README.md`](../../README.md), Hermes 쪽 동작은 [`hermes/docs/contract/INDEX.md`](../../docs/contract/INDEX.md) 가 갖는다.

## 원본 사진 조회 계약

`register_tool`로 독립 `attachment_inspect` 도구를 `fos-attachments` toolset에 등록한다.
기존 도구를 덮어쓰지 않는다. profile의 API 허용 목록과 gateway의 `FOS_ATTACHMENT_INSPECT_URL`을
함께 설정한다. 주소의 경로는 `/internal/hermes/attachment-inspect`이며 실제 운영 값은 운영 저장소가 갖는다.

입력은 양의 정수 `attachment_id`, 선택 정수 배열 `region=[x1,y1,x2,y2]`, 선택 boolean `overview`다.
`overview=true`와 `region`은 함께 받지 않는다. 개요 모드는 네 MIME 모두 CP 원본을 helper로 받아
표시 방향의 긴 변 최대 1600픽셀로 줄인 전체 개요를 만든다. JPEG의 공개 `draft`도 이 모드에서만 쓴다.
결과에는 개요임과 `display_width/height`, `result_width/height`를 명시한다.
모델은 개요로 위치를 보고 원본 표시 좌표의 region을 요청한다. 개요만 보고 작은 글자를 읽었다고 답하지 않는다.
region은 EXIF를 반영한 원본 표시 좌표이고 오른쪽·아래 끝은 제외한다.
모델이 임의 경로, URL, 사용자, profile을 정하지 못한다.
hook은 실제 session과 tool call id로 `_fos_ctx`와 `_fos_inspect`를 덮어쓴다.
플러그인 격리 profile과 서명 재료 누락은 hook에서 막으며 서버도 같은 요청을 거절한다.

`_fos_inspect`는 `issued_at_ms`, boolean `top_level`, `sig`다.
요청 digest는 첨부 번호의 십진 표현, 개행, region의 쉼표 구분 정수 표현(없으면 빈 문자열)을
SHA-256한 소문자 hex다. `overview=true`이면 끝에 개행과 `overview=1`을 덧붙여 해시한다.
생략과 false는 기존 digest와 같아 한 배포 동안 옛 CP 호출도 지원한다. 서명은 기존 토큰 해시 문자열 key로 다음 UTF-8 글의 HMAC-SHA256을 계산한다.

```text
v1-attachment-inspect
root_session_id
session_id
tool_call_id
issued_at_ms
request_digest
top_level이 참이면 1, 거짓이면 0
```

최상위 증명은 읽기 전용 state.db의 부모 사슬에 `source=subagent`가 없음을 확인한다.
압축된 최상위 session은 현재 correlation root 실행에서 읽고, subagent 사슬은 기존 origin에서 읽는다.
현재 실행 시작 전·60초 초과·미래 시각·한 시간 넘은 실행의 proof는 거절한다.
CP와 gateway의 시계를 동기화해야 하며 서로 다른 turn의 proof를 재사용할 수 없다.
요청자·대화·업로더·메시지 연결·삭제·만료와 실행 취소를 검증한다.

원본은 20MiB/60M 픽셀, 결과는 3MB/16M 픽셀로 제한한다. 바이트 한도를 넘는 결과는 화소를 그대로 두고 흰 배경의 JPEG로 압축한다.
JPEG/PNG는 crop 영역을 먼저 decode하고 픽셀을 줄이지 않는다. 한도 안의 정상 방향 전체는 원본 bytes를 유지한다.
회전·crop은 흰 배경으로 합성한 PNG이고 한도 안의 전체 PNG bytes는 투명을 보존한다.
GIF/WebP는 CP가 원본을 20MiB까지 반환하고 Linux helper가 기존 Pillow로 첫 표시 프레임을 PNG로 변환한다.
WebP의 RIFF 길이·padding·canvas·bitstream·모든 ANMF 치수와 GIF 논리 화면·첫 descriptor는 open 전에 검사한다.
codec의 size와 사전 치수가 같아야 decode하며 EXIF 표시 좌표와 PNG 결과의 RGBA alpha를 보존한다.
모든 뒤 프레임을 decode하지 않으며 움직임과 뒤 프레임은 확인하지 않았다고 native text와 요약에 적는다.
전체 결과가 크면 `region_required`, `display_width`, `display_height`, `orientation_applied=true`, `frame_index=0`을 반환한다.

plugin은 `_fos_owned_image_runtime_v1` 표준 모듈 이름으로 완성된 FIFO runtime을 원자적으로 게시한다.
profile별 module namespace와 reload 밖에 유지하며 프로세스를 재시작해야 runtime 버전이 바뀐다.
원본 수신 전에 프로세스당 한 handler의 차례를 확보한다. JPEG/PNG의 Java decode 슬롯은 별도다.
큐 대기 15초를 포함한 전체 기한은 30초이며 redirect를 거절한다.
원본을 받다가 5xx나 일시적인 연결 오류가 나면 남은 기한 안에서 같은 요청을 한 번 더 보낸다. 권한 거절과 변환 실패는 반복하지 않는다.
신뢰한 helper와 현재 Python을 shell 없이 실행하고 요청은 최대 64KiB 익명 pipe로 전달한다.
helper 출력은 10MiB, 메타데이터는 64KiB까지 읽고 stderr와 core dump는 남기지 않는다.
Linux helper는 Pillow open 전에 RLIMIT_AS 1.5GiB와 부모 종료 SIGKILL을 적용한다.
제한 불가 환경에서 GIF/WebP를 무제한 변환하지 않는다. timeout·권한 거절은 프로세스 그룹을 terminate·kill·wait한 뒤 슬롯을 반환한다.

`POST /internal/hermes/attachment-inspect/validate`는 원본과 같은 토큰·Origin·서명·freshness 경계를 거쳐 204를 반환한다.
본문은 원본 요청과 같고 bytes·새 grant·lease는 반환하지 않는다. `consume`도 호출하지 않는다.
개요 모드는 대기부터, GIF/WebP 기본 원본은 MIME 수신부터 약 500ms 간격과 종료 직전에 상태를 확인한다.
기본 JPEG/PNG는 변환하지 않으며 옛 CP의 decode 전후 상태 검증으로 동작한다. 삭제·만료·취소를 관측하면 결과를 버린다.
마지막 검증 뒤 provider 전송 전 경쟁까지 원자적으로 막거나 이미 보낸 픽셀을 회수하지는 못한다.
여러 gateway 프로세스에는 별도 슬롯이 생긴다. 실제 topology와 peak RSS·자동 조회는 운영 왕복으로 확인한다.

성공은 `_multimodal=True` dict이며 native `image_url.detail=original`을 돌려준다.
native 지원이 없어 요약만 모델에 남으면 판독 실패를 알리도록 조건문을 넣는다.
조회 완료 사건은 이미지 수신과 판독 품질을 보장하지 않는다.
실패는 JSON `error` 문자열이다. 서버 422의 `ATTACHMENT_INSPECTION_LIMIT`과 helper의 `region_required`는 개요나 원본 영역으로
사진별 3회 안에서 다시 조회하게 하고 손상·형식 불지원·다른 거절·timeout은 실패로 알린다.
인자가 틀린 호출은 `code` 가 `invalid_args` 이고 인자를 고쳐 다시 부르라는 다음 방법을 준다.
원본을 받지 못한 실패는 `code` 가 `original_unavailable` 이고, 맨 위 `error_type` 에 멈춘 단계 코드를 넣는다. 1.22.0 부터다.
같은 코드를 경고 한 줄로 남긴다. 실행 기록이 그 칸을 오류 종류로 읽는다(아래 「도구 기록을 보낸다」).
단계 코드는 `inspect_no_context`, `inspect_token_missing`, `inspect_url_invalid`, `inspect_bad_mime`, `inspect_bad_size` 처럼
`inspect_` 로 시작하고, helper 쪽은 `inspect_helper_http_<상태>`, `inspect_helper_bad_magic`, `inspect_helper_exit_<종료 코드>` 처럼
상태 숫자와 종류만 담는다. 목록은 `attachment_inspect.py`, `image_runtime.py`, `image_helper.py` 가 갖는다.
helper 의 stderr 는 버린다. traceback 에 원격 응답 글이 섞일 수 있어, 멈춘 단계는 helper 가 결과의 `stage` 칸으로 알린다.
hook 이 서명 전에 막은 호출은 모델에게 정해 둔 글만 주고 단계 코드는 경고에만 남긴다.
사진별 3회, 같은 호출 2회, 실행 전체 90회까지이며 30장 모두 전체·영역 조회를 할 수 있다.

근거는 [ADR-20261202 / attachment-inspect-tool](../../../docs/adr/ADR-20261202-attachment-inspect-tool.md)다.
등록·서명·HTTP 실패는 `test_attachment_inspect.py`, 실제 Hermes 함수의 native 변환과 오류 사건은
`test_attachment_native_contract.py`가 `HERMES_SOURCE`를 받아 확인한다. 실제 provider 수용은 배포 뒤 왕복으로 확인한다.

## fos-ctx 가 붙이는 것

`delegate_task` 의 `images` 와 `tasks[].images` 는 HTTP(S) 주소와 이미지 data URL 만 받는다.
로컬 파일 경로는 Docker 밖에서 읽히므로 hook 이 파일 읽기 전에 막는다. 이미지 없는 자식 실행은 유지한다.
이 제한은 `fos-ctx` 1.4.0 이 켜진 profile 에 적용한다. 기존 일반 profile 은 파일 갱신과 gateway reload 를,
플러그인은 재설치를 끝낸 뒤 로컬 이미지 거절을 확인해야 한다. hook 이 꺼진 profile 은 막지 못한다.

Control Plane 의 `agent_*` 도구는 이 값으로 부모 실행을 찾고, 서명이 없거나 틀리면 거절한다.
키와 서명 규칙은 [`hermes/plugins/fos-ctx/README.md`](README.md) 의 「`_fos_ctx` 계약」 이 소유한다.
`hermes/plugins/fos-ctx/tests/test_fos_ctx.py` 가 그 절의 기대 서명으로 plugin 을 검사한다.

| 도구 | 서명하지 못할 때 |
| --- | --- |
| `agent_*`, `memory_read`, `task_knowledge_read`, `task_knowledge_write`, `task_knowledge_result`, `memory_search`, `artifact_write`, `follow_up_propose`, `memory_remember`, `list_media_observations`, `record_media_observation`, `content_draft_write`, `content_draft_read`, `content_draft_image`, `content_draft_preview`, `content_draft_save` | 막는다. 모델에게 막은 이유가 간다 |
| 그 밖의 Control Plane MCP 도구 | 막지 않고 원래 인자 그대로 보낸다 |
| Control Plane MCP 가 아닌 도구 | 서명하지 않는다. `skill_manage` 는 아래처럼 막고, 안전 목록 밖의 도구는 아래 「도구 판정」 으로 묻는다 |

`memory_search`는 색인에서 빠진 항목도 현재 origin의 권한으로 제목과 일반 본문에서 관련도 순으로 찾는 읽기 도구다.
필수 서명이 없으면 호출 전에 막는다. 호출된 서버의 지연·SQL 실패는 빈 결과로 처리하지 않는다.
검색 규격과 본문을 읽는 순서는 [`docs/features/memory/memory/flow.md`](../../../docs/features/memory/memory/flow.md)의 "기억 검색의 구현 계약"이 갖는다.

**v2026.9.24 는 MCP 도구를 `tool_call` 중계 도구 뒤에 둔다.** 기본 설정 `tools.tool_search` 가 켜져 있어서다.
모델은 `tool_call` 로 `mcp__fos_assistant__<도구>` 를 부르고, Hermes 는 그때도 실제 도구 이름으로 `pre_tool_call` 을 부른다.
일회용 컨테이너에서 이 경로로 서명이 붙어 도착하는 것을 확인했다.

### skill_manage 를 막는다

올린 스킬은 Control Plane 이 쓰고 Hermes 는 읽기 전용으로 본다.
그래도 모델이 `skill_manage` 로 같은 이름의 로컬 스킬을 만들면 로컬이 먼저 선택되어 올린 스킬이 가려진다.
그래서 fos-ctx 를 켠 profile 에서는 `skill_manage` 를 막고 「이 환경에서는 스킬을 대화로 만들거나 고칠 수 없다. 에이전트 관리 화면에서 올린다」 를 돌려준다.
fos-ctx 를 켠 모든 profile 에 걸린다. 사람이 운영하는 profile 도 fos-ctx 가 있으면 대화로 스킬을 만들 수 없다.

### 자식 session 을 등록한다

최상위 run 의 `delegate_task` 자식은 부모 run 이 끝난 뒤에도 백그라운드로 돈다.
Control Plane 은 부모 run 으로 자식의 요청자를 찾지 못하므로, fos-ctx 가 `subagent_start` hook 에서 자식 session 의 부모와 루트를 등록한다.
경로, 본문, 서명, 응답은 [`hermes/plugins/fos-ctx/README.md`](README.md) 「하위 에이전트 session 등록 계약」 이 소유한다.

| 항목 | 값 |
| --- | --- |
| 주소 | 위 「운영 값」 의 자식 session 등록 주소. 운영이 준다 |
| 인증 | 그 profile 의 MCP 토큰 |
| 제한 시간 | 3초. 연결 실패와 5xx 에만 한 번 더 부른다 |
| 실패 | 로그만 남긴다. 등록이 없는 자식의 호출은 Control Plane 이 거절한다 |

Hermes 는 자식을 만드는 자리에서 부모 스레드로 이 hook 을 동기로 부른다. 그래서 등록이 자식의 첫 도구 호출보다 먼저 끝난다.
일회용 컨테이너에서 부모 run 이 0.25초에 끝나고 등록이 0.12초에 도착했다.
등록 로그는 `fos-ctx: 자식 session 을 등록했다 (시도 N)` 이고, 실패하면 상태 코드나 예외 종류만 남는다.

등록 본문에는 `reports_stop: true` 와 hook 이 받은 `child_goal` 을 넣는다(1.12.0 부터).
자식이 끝나면 `subagent_stop` hook 이 끝 소식을 보내고, Control Plane 은 그 결과로 부모 대화의 다음 답을 연다.
경로, 본문, 서명, 응답은 아래 「하위 에이전트 끝 소식 계약」 이 소유한다.

| 항목 | 값 |
| --- | --- |
| 주소 | 자식 session 등록 주소 끝에 `/stop` 을 붙인 것. 운영 값을 따로 두지 않는다 |
| 인증, 제한 시간, 다시 보내기 | 등록과 같다. 4xx(등록 줄이 없는 404 포함)는 다시 보내지 않는다 |
| 실패 | 로그만 남긴다. 그 자식은 Control Plane 의 기한 알림으로 끝난다. 결과는 결과 줄을 남기는 `default` profile 에서만 Hermes 이력에 남는다 |
| 깨울 자식이 아닌 자식 | 손자 자식도 보낸다. `subagent_stop` 에는 `parent_subagent_id` 가 없어 플러그인이 가리지 못하고, 서버가 `ignored` 로 답한다 |

Hermes 는 부모의 마무리 잠금 안에서 자식마다 이 hook 을 잇달아 부른다. 보내기가 늦으면 부모 session 의 결과 줄도 그만큼 늦게 남는다.
로그는 `fos-ctx: 하위 에이전트 끝 소식을 보냈다 (시도 N)` 이고, 실패하면 상태 코드나 예외 종류만 남는다. 결과 글과 맡긴 일은 남기지 않는다.

### 플러그인 도구 호출을 묻는다

profile 디렉터리에 이름 대응 파일 `.fos-connector-tools.json` 이 있으면 fos-ctx 는 그 profile 의 플러그인 MCP 도구 호출마다 Control Plane 에 묻고 답대로 한다.
경로와 인증, 서명할 글, Control Plane 이 판정하는 단계는 [`docs/features/connectors/connector-policy/flow.md`](../../../docs/features/connectors/connector-policy/flow.md) 의 "도구 호출 판정" 이 소유한다.
요청 칸은 Control Plane 의 `ConnectorPolicyRequest` 가, 응답 칸은 `ConnectionDtos.ConnectorPolicyResponse` 가, 판정 조건과 순서는 `ToolPolicyDecision` 이 갖는다.
대응 파일이 없는 profile 에서는 아래 처리를 하지 않는다.

대응 파일의 `isolated` 칸이 profile 의 방식을 정한다. 칸의 뜻은 같은 문서의 「이름 대응」 이 갖는다.

| 방식 | `isolated` | 어떤 profile 인가 |
| --- | --- | --- |
| 옛 설치 profile | 없거나 `true` | 플러그인마다 만든 전용 profile. Control Plane MCP 가 없고 플러그인 서버만 있다 |
| 바인딩 profile | `false` | 일반 에이전트의 profile 에 플러그인을 붙인 것. Control Plane MCP, 내장 도구, 운영자가 넣은 다른 MCP 서버가 함께 있다 |

| hook 이 본 것 | 옛 설치 profile | 바인딩 profile |
| --- | --- | --- |
| `skill_manage` | 위와 같이 막는다 | 같다 |
| 대응 파일을 읽지 못한다. `isolated` 가 boolean 이 아닌 것도 같다 | `mcp__` 도구와 `execute_code` 를 모두 막는다. Control Plane MCP 의 도구도 막는다. 옛 설치 profile 일 수 있고, 그 profile 에는 Control Plane MCP 가 없기 때문이다. 그 밖의 도구는 건드리지 않는다 | 같다 |
| 대응 파일의 서버와 맞는 도구 | 등록 이름이 Control Plane MCP 의 접두사로 시작해도 Control Plane 에 묻는다. `_fos_ctx` 를 붙이지 않는다 | 같다 |
| 대응 파일의 어느 서버와도 맞지 않는 Control Plane MCP 의 도구 | 위와 같이 `_fos_ctx` 를 붙인다 | 같다 |
| `execute_code` | 막는다. 실행 맥락 없이 도구를 부르는 경로다 | 건드리지 않는다. 그 안에서 부른 플러그인 도구는 `tool_call_id` 가 없어 아래 규칙으로 막힌다 |
| `mcp__` 로 시작하지 않는 도구 | 건드리지 않는다 | 같다 |
| `prefix` 가 맞는 서버가 없는 `mcp__` 도구 | 막는다. Control Plane 에 묻지 않는다 | 건드리지 않는다. 운영자가 넣은 다른 MCP 서버의 도구다 |
| `session_id` 나 `tool_call_id` 가 없거나 인자가 객체가 아니다 | 막는다. Control Plane 에 묻지 않는다 | 같다 |
| 직렬화한 인자 글이 UTF-8 로 60KB 를 넘는다 | 막는다. Control Plane 에 묻지 않는다 | 같다 |
| 대응 파일에 없는 도구 | `tool` 을 `null` 로 묻는다 | 같다. manifest 를 읽지 못해 `tools` 가 빈 서버의 도구도 여기 온다 |
| 답이 200 의 `allow` | 통과한다. 답에 결제 넘기기 맥락 `payment_context` 가 모양대로 있으면 `{"action": "modify", "args": {"_fos_payment": <맥락>}}` 로 넣고, 없거나 모양이 틀린데 모델 인자에 `_fos_payment` 가 있으면 `null` 로 덮는다(1.9.0 부터). 이름 대응에서 그 서버가 `credential: true`(실행기 중계 정의)이고 답에 일회용 값 표식 `credential` 이 모양대로 있으면 `_fos_credential` 로 넣고, 아니면 모델 인자의 `_fos_credential` 을 `null` 로 덮는다. 두 인자는 한 `modify` 에 함께 넣는다(1.23.0 부터, [사용자 비밀값 보관 설계](../../../docs/features/platform/user-secret-store/design.md) 의 "값 표식") | 같다 |
| 답이 200 의 `block` 이고 글이 있다 | 그 글로 막는다 | 같다 |
| 주소나 토큰이 없다, 제한 시간 안에 답이 없다, 200 이 아니다, 답을 읽지 못한다, 예외가 났다 | 정해 둔 글로 막는다 | 같다 |

**바인딩 profile 은 대응 파일에 그 profile 의 모든 플러그인 서버가 실려 있다는 데 기댄다.**
대응에 없는 `mcp__` 도구를 통과시키므로, 실리지 않은 플러그인 서버가 있으면 그 서버의 도구가 판정 없이 나간다.
대시보드 plugin 의 바인딩 설치와 떼기가 소유 기록의 모든 서버를 싣고, manifest 를 읽지 못했거나 소유 기록의 서버 이름이나 실행 정의가 지금 manifest 와 다른 서버는 소유 기록의 이름으로 빈 `tools` 와 함께 싣는다.
뗀 서버도 빈 `tools` 로 남긴다. 떼기 전에 시작한 실행이 그 서버를 쥐고 있어도 그 호출을 묻는다.

**바인딩 profile 의 플러그인 도구 결과는 `<external-data>` 로 감싼다.**
fos-ctx 의 `transform_tool_result` hook 이 대응 파일의 서버와 맞는 도구의 결과가 글이면 Control Plane 의 `ExternalData` 와 같은 모양으로 바꾼다.
안내 문장 한 줄, `<external-data>` 줄, 본문, `</external-data>` 줄이다. 본문 안의 닫는 표시는 대소문자와 안쪽 공백에 상관없이 `<\/external-data>` 로 바꾼다.
오류 글도 감싼다. 조회 재시도를 소진한 것으로 확인된 오류에는 닫는 표시 뒤에 다음 방법을 한 줄로 덧붙인다. 격리 profile 은 오류 JSON 의 `message` 만 이 안내로 바꾼다.
**플러그인 도구를 틀린 인자로 불렀으면 닫는 표시 뒤에 맞는 인자 이름을 덧붙인다.** 도구가 Hermes 에 등록한 입력 스키마의 이름과 비교한다. 플러그인 서버는 모르는 인자를 버리고 입력 오류 코드만 돌려주고, Hermes 는 내장 도구에만 맞는 이름을 알려 주기 때문이다(`argument_names.py`).

- 스키마에 없는 인자가 있거나 플러그인이 `_INVALID_INPUT` 으로 끝나는 코드로 거절했을 때만 붙인다. 인자를 비워 부른 호출도 거절되면 이름을 받는다.
- 고쳐서 다시 부르라는 말은 `_INVALID_INPUT` 코드로 거절된 호출에만 붙인다. 다른 결과는 이미 실행됐을 수 있어 이름만 알린다. `strictObject` 스키마라 SDK 가 먼저 거절한 결과에도 이 코드가 없어 이름만 붙는다.
- 인자의 값은 적지 않는다. fos-ctx 가 넣은 `_fos_` 인자는 이름도 적지 않는다. 이름으로 보기 어려운 긴 글은 개수만 적는다.
- 스키마가 다른 이름을 받는다고 했거나 도구의 등록을 찾지 못하면 붙이지 않는다. 안내를 만들다 예외가 나도 결과는 감싸서 보낸다.

판정이 막은 호출은 이 hook 을 거치지 않으므로 여기 온 오류 글은 플러그인 서버가 낸 것이다.
글이 아닌 결과, 다른 도구, 옛 설치 profile 은 바꾸지 않는다. 대응 파일을 읽지 못하거나 예외가 나면 바꾸지 않고, Hermes 의 `<untrusted_tool_result>` 감싸기만 남는다.
Hermes 가 이 hook 을 언제 부르는지는 [`hermes/docs/contract/tool-hooks.md`](../../docs/contract/tool-hooks.md#도구-결과를-바꾸는-hook) 의 "도구 결과를 바꾸는 hook" 이 갖는다.

hook 은 등록 이름이 대응 파일의 `tools` 에 있는 서버를 먼저 고르고, 없을 때만 `prefix` 가 맞는 서버를 고른다. `prefix` 가 여럿 맞으면 가장 긴 것을 고른다.
서버 이름이 다른 서버 이름의 앞부분일 때 원래 도구 이름을 엉뚱한 서버에서 찾지 않게 한다.

| 항목 | 값 |
| --- | --- |
| 주소 | 위 「운영 값」 의 플러그인 정책 주소. 운영이 준다 |
| 인증 | 그 profile 의 MCP 토큰 |
| 제한 시간 | 시도마다 3초(`POLICY_TIMEOUT`). 이름 대응의 `offer_tools`(상품 고르기 카드)와 `prepare_tools`(금융 준비)에 있는 도구만 25초(`SLOW_POLICY_TIMEOUT`)다. Control Plane 이 판정 안에서 외부 서비스를 읽기 때문이고, Hermes 의 hook callback 상한(기본 30초)보다 짧다. 연결 실패, 시간 초과, 5xx 에만 같은 판정을 한 번 더 묻는다. 두 시도는 25초 기한을 공유한다. 결제 맥락이 필요한 도구와 이를 구분할 수 없는 옛 이름 대응 파일, `prepare_tools` 의 도구는 한 번만 묻는다. 판정이 없으면 남은 횟수 0을 알리고 막는다. `prepare_tools` 의 도구는 대신 승인 카드가 만들어졌는지 모른다는 글(`PREPARE_UNKNOWN_MESSAGE`)로 막는다 |
| 로그 | 상태 코드나 예외 종류만 남긴다. 토큰, 서명, 인자, 응답 본문은 남기지 않는다 |

막을 때는 늘 글이 든 `block` 을 돌려준다. Hermes 는 글이 없는 `block` 을 통과로 읽는다. 예외의 본문을 글에 넣지 않는다.
`hermes/plugins/fos-ctx/tests/test_fos_ctx.py` 가 서버 쪽 검사와 같은 서명 확인 값으로 plugin 을 검사한다.

Hermes 가 보이는 도구 이름은 `mcp__fos_assistant__<도구>` 다. 서버 이름의 `-` 가 `_` 로 바뀐다.
서명에는 앞부분을 뗀 서버 쪽 이름을 넣는다. 서버 이름을 바꾸면 plugin 의 `TOOL_PREFIX` 도 함께 바꾼다.

### 화면 넘기기를 알린다

플러그인이 사람에게 "내 브라우저" 화면을 넘기면 대화에 카드를 띄우도록 Control Plane 에 알린다. 1.6.0 부터이고, 1.7.0 부터 오류가 아닌 결과도 받으며, 1.8.0 부터 `bot_check`, `unexpected_page` 도 보낸다. 1.10.0 부터 사람이 브라우저를 쥐어 멈춘 `human_browser` 를 보내고, 그 단계는 탭이 없어도 보낸다(fos-assistant [ADR-20261111 / connector-handoff](../../../browser/docs/adr/ADR-20261111-connector-handoff.md)). 1.24.0 부터 플러그인 연결 칸이 비었거나 서비스가 거절해 멈춘 `connection` 을 탭 없이 보낸다. 대화에 연결 카드가 뜬다(fos-assistant [대화 안 로그인 설계](../../../docs/features/browser/in-chat-login/design.md) 의 "PR5 연결 칸을 대화에서 받기").
`transform_tool_result` hook 이 대응 파일의 서버와 맞는 도구의 결과에서 두 모양 가운데 하나를 찾는다. 옛 설치 profile 과 바인딩 profile 이 같다.

- 새 모양: 오류가 아닌 결과 `{"status": "HUMAN_ACTION_REQUIRED", "message", "handoff": {"code", "need", "tab"}}`. 플러그인이 낸다. Hermes 는 이 결과를 `{"result": "<플러그인 글>"}` 로 바꾸므로 바깥 `result` 가 글이면 한 번 더 읽는다
- 옛 모양: 오류 `{"error": {"code", "handoff": {"need", "tab"}}}`. 새 모양을 내기 전에 배포된 플러그인이 내므로 받기를 남긴다. Hermes 는 `isError` 결과를 `{"error": "<플러그인 글>"}` 로 바꾸므로 바깥 `error` 가 글이면 한 번 더 읽는다

새 모양은 `isError` 가 없어 Hermes 의 MCP 서버 연속 실패 집계(3회, 60초 정지)에 들어가지 않는다. 사람이 풀고 돌아와도 그 서버의 호출이 막히지 않는다. 배포는 fos-ctx 를 먼저 올리고 플러그인을 나중에 올린다. 순서가 바뀌면 그 사이에 카드가 뜨지 않는다.

| 칸 | 값 |
| --- | --- |
| 주소 | `FOS_CTX_POLICY_URL` 의 마지막 경로 조각을 `connector-handoff` 로 바꾼 것(`/internal/hermes/connector-handoff`). http(s) 가 아니거나 없으면 보내지 않는다 |
| 인증 | `Authorization: Bearer <그 profile 의 MCP 토큰>` |
| 본문 | `{"v": 1, "root_session_id", "session_id", "tool_call_id", "hermes_tool", "code", "need", "tab", "sig"}`. 탭 없는 `human_browser` 와 `connection` 은 `tab` 칸을 뺀다. `need` 가 `login` 이면 서명하지 않는 `"relogin": true` 를 더한다 |
| 서명할 글 | `v1-connector-handoff`, `hermes_tool`, 루트 session, session, `tool_call_id`, `code`, `need`, `tab` 을 `\n` 하나로 이은 UTF-8. 탭이 없으면 그 자리는 빈 글이다. key 는 `_fos_ctx` 와 같다 |
| 보내지 않는 것 | `need` 가 `login`, `captcha`, `device_check`, `bot_check`, `unexpected_page`, `human_browser`, `connection` 밖이거나, `code` 가 대문자, 숫자, 밑줄 64자 밖이거나, `tab` 이 영문자와 숫자 128자 밖이다. 탭이 없으면 `human_browser` 와 `connection` 만 보낸다 |
| 제한 시간 | `POLICY_TIMEOUT`. `login` 은 `RELOGIN_TIMEOUT`(25초)이다. Hermes 의 hook callback 상한(기본 30초)보다 짧다. 한 번만 부른다 |
| 다시 로그인 | `login` 에 `{"relogged": true}` 로 답하면 Control Plane 이 저장한 로그인으로 다시 로그인한 것이다. 결과를 `<external-data>` 로 감싸지 않은 `RELOGGED_RESULT`(`[다시 로그인]` 으로 시작) 로 바꾼다. 격리 profile 도 같다 |
| 로그인 카드 | `login` 에 `{"login_card": true}` 로 답하면 Control Plane 이 대화에 로그인 카드를 띄운 것이다(1.26.0 부터). 결과를 `<external-data>` 로 감싸지 않은 `LOGIN_CARD_RESULT`(`[로그인 카드]` 로 시작) 로 바꿔, 플러그인 글의 "내 브라우저" 안내 대신 대화의 로그인 카드를 가리킨다. 격리 profile 도 같다. `relogged` 가 함께 참이면 다시 로그인이 먼저다. 그 밖의 답이면 결과는 그대로다 |
| 실패 | 상태 코드나 예외 종류만 로그에 남기고 결과는 바꾸지 않는다. 카드가 없을 뿐 모델은 결과의 안내 글을 받는다 |

확인 값: 위 "도구 판정" 의 key, 등록 이름 `mcp__demo__write_note`, 루트 `fos-root-1`, session `fos-session-1`, 호출 `call_1`, 코드 `DEMO_LOGIN_REQUIRED`, `login`, 탭 `TAB1` 의 서명은 `b335ba30659f0bc2396026c66f20ee5643e6fd7989e3a0fa8c7c601498befee3` 다. backend 의 `ConnectorHandoffRequestTest` 도 같은 값을 쓴다. 같은 칸에 코드 `DEMO_BROWSER_IN_USE`, `human_browser`, 탭 없음의 서명은 `19ead4bb3f5a9ae30dd75e7abf896c9fed9db0f4ee6939f58ce5d3a4ff7105a1` 이고, 코드 `DEMO_CONNECTION_REQUIRED`, `connection`, 탭 없음의 서명은 `24b418da6b462c3ac87c879e3f27ec2833c81d4baafdc68b5c3705cfb742aafa` 이다.

### 만든 그림을 올린다

Hermes 의 `image_generate` 가 만든 그림을 Control Plane 에 올려 요청자의 대화에 보이게 한다. 1.13.0 부터다(fos-assistant [ADR-20261119 / generated-image](../../../docs/adr/ADR-20261119-generated-image.md)).
Hermes 는 그림을 그 profile 의 캐시 폴더에 쓰고 모델에게 호스트 경로를 돌려준다. 그 경로가 답에 적히면 운영 서버의 디렉터리 구조가 화면에 보인다.

- `pre_tool_call` 은 도구 판정을 통과한 `image_generate` 호출에서 지시문 첫 줄의 `제목: <제목>` 줄을 뗀다. `{"action": "modify", "args": {"prompt": <나머지>}}` 를 돌려주고 뗀 제목은 결과 hook 이 꺼낼 때까지 프로세스 메모리에 둔다. 제목 줄이 없거나 그 줄뿐이면 고치지 않는다. 판정이 막은 호출은 그 결과를 그대로 돌려준다
- `transform_tool_result` 는 결과가 `success` 이고 `image`(실행 공간이 있으면 `host_image`)가 Hermes 홈의 `cache/generated/images` 아래 일반 파일일 때만 올린다. 링크를 푼 실제 경로로 본다. 실패한 결과와 원격 주소, 그 폴더 밖의 경로는 건드리지 않는다
- 올린 뒤 모델이 받는 결과에는 경로가 없다. 성공이면 `{"success": true, "saved": true, "title", "message"}` 이고, 그 호출이 링크 사진을 받았으면 `source_sites`(실제로 받은 링크의 호스트 목록) 를 더 돌려준다. 정확한 링크는 서명해 화면의 참고한 링크에만 남기고 답에 경로·쿼리를 옮기지 않는다. 올리지 못했으면 `{"success": false, "error"}` 다. 성공하면 캐시의 원본을 지운다
- hook 안의 모든 예외는 올리지 못한 결과로 바꾼다. 예외를 던지면 Hermes 가 경로가 든 원래 결과를 모델에게 준다

| 칸 | 값 |
| --- | --- |
| 주소 | `FOS_CTX_POLICY_URL` 의 마지막 경로 조각을 `generated-image` 로 바꾼 것(`/internal/hermes/generated-image`). http(s) 가 아니거나 없으면 올리지 못한 결과로 바꾼다 |
| 인증 | `Authorization: Bearer <그 profile 의 MCP 토큰>` |
| 본문 | `multipart/form-data`. 조각 `meta` 는 JSON `{"v": 1, "root_session_id", "session_id", "tool_call_id", "title", "prompt", "sig"}` 이고, 그 호출이 링크 사진을 받았으면 `"source_links"`(받은 주소 목록, 쓴 순서)가 더 붙는다(1.15.0 부터). 그 가운데 Control Plane 이 비서가 찾은 주소라고 알린 것이 있으면 `"found_links"`(그 주소 목록, 같은 순서)가 더 붙는다(1.17.0 부터). 조각 `image` 는 그림 바이트 그대로다. 그림을 JSON 의 base64 로 보내지 않는다 |
| 서명할 글 | `v1-generated-image`, 루트 session, session, `tool_call_id`, 그림 바이트의 SHA-256, 제목의 SHA-256, 지시문의 SHA-256 을 `\n` 하나로 이은 UTF-8. `source_links` 가 있으면 주소를 `\n` 으로 이은 글의 SHA-256 을 여덟째 줄로 더한다. 없으면 일곱 줄 그대로다. `found_links` 가 있으면 같은 방법으로 아홉째 줄을 더한다. 해시는 소문자 16진수이고 제목이 없으면 빈 글의 해시다. key 는 `_fos_ctx` 와 같다 |
| 보내지 않는 것 | `tool_call_id` 나 session 이 빈 호출, `MAX_BYTES`(20MiB)를 넘는 그림. 올리지 못한 결과로 바꾼다 |
| 답 | 200 의 `{"title"}` 이면 그 제목으로 성공 결과를 만든다 |
| 그 밖의 답(404 포함) | 올리지 못한 결과로 바꾼다. 그림 파일은 남긴다 |
| 제한 시간 | 시도마다 `UPLOAD_TIMEOUT`(12초). 시간 초과와 5xx 에만 한 번 더 보낸다. 호출 번호와 그림을 포함한 본문이 같아서 서버가 처음 저장한 결과를 돌려준다 |

확인 값: 위 「도구 판정」 의 key, 루트 `fos-root-1`, session `fos-session-1`, 호출 `call_1`, 그림 바이트 `image-bytes`, 제목 `수채화 고양이`, 지시문 `창가에 앉은 고양이` 의 서명은 `d5c850a5926fcf396a1e87367d88573994150da200a6ce78a4270388394d69ee` 다. backend 의 `GeneratedImageEndpointTest` 도 같은 값을 쓴다.
같은 값에 `source_links` `["https://shop.example.com/goods/1", "https://img.example.com/p.png"]` 를 더한 서명은 `83a6e8ece6d9e2216497754042c3bd80e85792e7136c95ee91ea4bfa44cefd9d` 다. 거기에 `found_links` `["https://img.example.com/p.png"]` 를 더한 서명은 `17c5d8291617836751c5f1a4491fda52a7e186e9138809060ba56fa802e5f9fd` 다.

### 그림을 고칠 사진을 받는다

`image_generate` 의 바탕(`image_url`)과 참고(`reference_image_urls`)를 Control Plane 에서 받아 넘긴다. 1.14.0 부터다(fos-assistant [ADR-20261120 / image-source](../../../docs/adr/ADR-20261120-image-source.md)).
실행 공간에는 그 사용자의 모든 대화의 사진이 붙어 있어, 모델이 적은 경로를 그대로 두면 다른 대화의 사진을 쓸 수 있다.

- `pre_tool_call` 은 도구 판정을 통과한 `image_generate` 호출에서 두 인자의 값이 모두 `attachment:<첨부 번호>`, `generated:<제목>`, `link:<사용자가 보낸 주소나 검색·읽기 결과에 나온 주소>`(1.15.0 부터, fos-assistant [ADR-20261120 / link-image-source](../../../docs/adr/ADR-20261120-link-image-source.md). 찾은 주소는 아래 「찾은 주소를 알린다」 가 알린 것만 받는다) 가운데 하나인지 본다. 하나라도 아니거나 합쳐 `MAX_SOURCES`(16)장을 넘으면 묻지 않고 막는다
- 가리킴을 하나씩 받아 Hermes 홈의 `cache/fos-image-sources/` 에 무작위 이름으로 쓰고, 두 인자를 그 경로로 바꾼 `modify` 를 돌려준다. 제목 줄 떼기와 한 `modify` 로 묶는다. 같은 가리킴은 한 번만 받는다
- 하나라도 받지 못하면 받은 사본을 지우고, 가리킴마다 까닭을 한 줄씩 적은 글로 막는다. 글은 「그림을 만들지 않았다」 로 시작하고 줄마다 다음 방법이나 바로 알림이 붙는다
- 링크 가리킴을 받으면 응답 머리 `X-Image-Source-Link` 의 받은 주소를 사본과 같은 호출 키로 기억한다. 머리가 없으면 받지 못한 것으로 본다
- 응답 머리 `X-Image-Source-Found: 1` 이 함께 있으면 그 주소를 찾은 주소로도 기억한다
- 응답 머리 `X-Image-Source-Preview` 가 `twitter` 나 `json-ld` 면 후보 이름을 같은 호출 키로 기억하고, 그림을 올린 뒤 결과의 `message` 끝에 대표 사진 대신 다른 사진을 썼으니 답에 알리라는 한 줄을 덧붙인다(1.47.0 부터, fos-assistant [도구 실패 뒤 다른 방법 설계](../../../docs/features/agent/tool-fallback/design.md) 의 「링크 사진 후보」). `og` 이거나 머리가 없거나 모르는 값이면 덧붙이지 않는다
- `transform_tool_result` 는 기억한 링크를 먼저 읽어 그림 올리기의 `source_links` 와 `found_links` 로 넘기고, 그 호출의 사본과 링크를 지운다. 같은 호출 키의 새 준비나 차단 시 앞 호출의 사본과 링크를 지운다. 결과 hook 이 돌지 못한 사본은 다음 받기 때 1시간이 지난 것부터 지운다
- 두 인자가 모두 비면 묻지 않는다. 가리킴 없는 그림 만들기는 이전과 같다

| 칸 | 값 |
| --- | --- |
| 주소 | `FOS_CTX_POLICY_URL` 의 마지막 경로 조각을 `image-source` 로 바꾼 것(`/internal/hermes/image-source`) |
| 인증 | `Authorization: Bearer <그 profile 의 MCP 토큰>` |
| 본문 | JSON `{"_fos_ctx": <도구 이름 image_generate 로 서명한 맥락>, "source": "<가리킴>"}`. 맥락은 MCP 호출의 `_fos_ctx` 와 같다 |
| 200 | 본문이 원본 바이트이고 `Content-Type` 이 PNG, JPEG, GIF, WebP 가운데 하나다. 20MiB 를 넘으면 받지 못한 것으로 본다. 링크 가리킴이면 `X-Image-Source-Link` 에 Control Plane 이 정해진 꼴로 바꾼 받은 주소가 있다. 비서가 찾은 주소로 받았으면 `X-Image-Source-Found: 1` 이 붙는다. 링크가 웹 페이지면 받은 사진 후보의 이름(`og`, `twitter`, `json-ld`)이 `X-Image-Source-Preview` 에 있다 |
| 422 `IMAGE_SOURCE_UNKNOWN` | 이 대화에 보낸 사진, 링크나 이 대화에서 만든 그림이 아니다. 다음 방법: 맞는 가리킴을 찾아 다시 부르고, 스스로 적은 주소나 `execute_code` 안에서 얻은 주소였으면 `web_search` 나 `web_extract` 를 직접 불러 본문의 사진 주소로 다시 부른다. 없으면 설명만으로 비슷하게 그려 넣지 말고 사진이나 링크를 보내 달라고 먼저 알린다 |
| 422 `IMAGE_SOURCE_LINK_BLOCKED` | 열 수 없는 주소다(https 아님, 내부망이나 금지 목록, 넘기기 초과). 다음 방법: 찾을 수 있는 대상이면 결과의 다른 사진(다른 판매처의 같은 상품)으로 link: 를 바꿔 다시 부른다. 실존 인물의 얼굴, 로고, 캐릭터 자체면 찾지 않는다. 그림 한 장에 다른 사진 3장까지다. 사용자가 보낸 링크였으면 그 대상을 찾아 시도한다. 쓸 사진이 더 없으면 설명만으로 비슷하게 그려 넣지 말고, 사진을 찾지 못한 것과 사용자가 사진을 올리거나 링크를 보내면 된다는 것을 먼저 알린다 |
| 422 `IMAGE_SOURCE_LINK_NO_IMAGE` | 링크에서 쓸 수 있는 사진을 찾지 못했다(웹 페이지면 Control Plane 이 페이지의 사진 후보를 모두 받아 본 뒤다). 다음 방법: 찾을 수 있는 대상이면 결과의 다른 사진(다른 판매처의 같은 상품)으로 link: 를 바꿔 다시 부른다. 실존 인물의 얼굴, 로고, 캐릭터 자체면 찾지 않는다. 그림 한 장에 다른 사진 3장까지다. 사용자가 보낸 링크였으면 그 대상을 찾아 시도한다. 쓸 사진이 더 없으면 설명만으로 비슷하게 그려 넣지 말고, 사진을 찾지 못한 것과 사용자가 사진을 올리거나 링크를 보내면 된다는 것을 먼저 알린다 |
| 422 `IMAGE_SOURCE_LINK_TOO_LARGE` | 사진이 너무 크다. 다음 방법: 찾을 수 있는 대상이면 결과의 다른 사진(다른 판매처의 같은 상품)으로 link: 를 바꿔 다시 부른다. 실존 인물의 얼굴, 로고, 캐릭터 자체면 찾지 않는다. 그림 한 장에 다른 사진 3장까지다. 사용자가 보낸 링크였으면 그 대상을 찾아 시도한다. 쓸 사진이 더 없으면 설명만으로 비슷하게 그려 넣지 말고, 사진을 찾지 못한 것과 사용자가 사진을 올리거나 링크를 보내면 된다는 것을 먼저 알린다 |
| 502 `IMAGE_SOURCE_LINK_FAILED` | 링크를 열지 못했다. 쇼핑몰이 막았을 수 있다. 다음 방법: 찾을 수 있는 대상이면 결과의 다른 사진(다른 판매처의 같은 상품)으로 link: 를 바꿔 다시 부른다. 실존 인물의 얼굴, 로고, 캐릭터 자체면 찾지 않는다. 그림 한 장에 다른 사진 3장까지다. 사용자가 보낸 링크였으면 그 대상을 찾아 시도한다. 쓸 사진이 더 없으면 설명만으로 비슷하게 그려 넣지 말고, 사진을 찾지 못한 것과 사용자가 사진을 올리거나 링크를 보내면 된다는 것을 먼저 알린다 |
| 410 `IMAGE_SOURCE_GONE` | 지웠거나 보관 기간이 지났다. 사용자에게 바로 알린다. 만든 그림(`generated:`)이면 다음 방법: 다음 장면에서 그 그림을 빼고 인물 줄만으로 다시 부른다 |
| 그 밖의 답(404 포함), 제한 시간 | 받지 못했다고 막는다. 다음 방법: 설명만으로 비슷하게 그려 넣지 말고 잠시 뒤 다시 해 달라고 알린다 |
| 제한 시간 | 한 호출의 모든 가리킴을 합쳐 `FETCH_BUDGET`(15초) |
| 맥락이 없다 | `tool_call_id` 나 session 이 빈 호출(코드 실행 안의 호출)은 막는다 |

막는 글은 「그림을 만들지 않았다」 로 시작하고 문제 줄마다 끝 줄이 붙는다. fos-ctx 가 모델에게 직접 쓰는 실패 글은 모두 「다음 방법: …」 이나 「사용자에게 바로 알린다.」 한 줄로 끝나고, 그 줄은 `next_step.py` 가 만든다(fos-assistant [도구 실패 뒤 다른 방법 스펙](../../../docs/features/agent/tool-fallback/spec.md) 의 REQ3). Control Plane 이 보낸 판정 글은 이미 끝 줄이 있어 덧붙이지 않는다.
링크 사진을 받지 못한 네 까닭(열 수 없음, 사진 없음, 너무 큼, 열지 못함)의 끝 줄은 「결과의 다른 사진으로 바꿔 다시 부르고, 없으면 그리지 않고 알린다」 다(1.17.0 부터, fos-assistant 스펙 agent-found-image REQ6). 대화에 없는 주소의 끝 줄은 그 페이지를 `web_extract` 로 직접 읽고 본문의 사진 주소로 다시 부르게 한다.
링크(`link:`)를 쓰지 못한 줄에는 끝 줄 앞에 「다음 장면이고 앞 그림은 쓸 수 있으면 이 링크를 빼고 앞 그림만 참고로 다시 부른다」 를 넣는다(스펙 generated-image DECISION52).

### 만든 그림과 첨부 사진을 확인한다

1.35.0 부터 `vision_analyze` 의 `image_url` 에도 `generated:<그림 제목>` 과 `attachment:<첨부 번호>` 를 쓸 수 있다.
도구 판정을 먼저 통과해야 하며, 위 받기 경로와 같은 서명과 대화 권한 확인을 거쳐 사본으로 바꾼다. 질문과 영역 인자는 그대로 넘긴다.
받기를 실패하면 사진을 분석하지 못한 까닭을 알린다. 결과 hook 은 분석의 성공 여부와 관계없이 사본을 지우며 결과의 사본 경로를 가린다.
같은 session 에서 같은 가리킴과 내용이면 같은 사본 이름으로 받아 Hermes 가 반복 분석을 셀 수 있게 한다. 병렬로 분석하는 사본은 마지막 호출이 끝날 때 지운다.
도구가 예외로 끝나 결과 hook 이 돌지 않은 사본은 다음 받기에서 1시간이 지난 것을 지운다. 그림 만들기와 분석의 실패 인자 및 오류 글에서 사본 경로를 가린 뒤 실행 기록으로 보낸다.
원격 주소, data URL, 파일 경로를 직접 넘기던 기존 분석 호출은 도구 판정대로 처리한다.

### 찾은 주소를 알린다

비서가 웹 검색과 페이지 읽기로 찾은 주소를 Control Plane 에 알린다(1.16.0 부터). Control Plane 은 그 주소의 해시를 대화에 남기고, 모델이 `image_generate` 에 `link:` 로 가리킨 주소가 사용자 메시지에 없으면 이 해시에 있을 때만 사진을 받는다(fos-assistant [ADR-20261121 / found-link-image-source](../../../docs/adr/ADR-20261121-found-link-image-source.md)). 구현은 `found_links.py` 다.

- `transform_tool_result` 는 도구 이름이 `web_search` 나 `web_extract` 이고 session 과 `tool_call_id` 가 있을 때 결과 글을 JSON 으로 읽어 주소 후보를 뽑는다. `execute_code` 안에서 돈 호출은 `tool_call_id` 가 없어 알리지 않는다
- `web_search` 는 `success` 가 참일 때 `data.web[]` 항목의 `url`, `title`, `description` 에서 `http://`, `https://` 주소를 뽑는다. 실패 응답의 `error` 글은 읽지 않는다. 기준 주소는 없다
- `web_extract` 는 `error` 가 없는 항목마다 `content` 에서 절대 주소, 마크다운 링크와 사진의 대상, `src` 와 `href` 속성 값을 뽑는다. 항목의 `url` 은 비서가 적어 넣은 주소라 후보가 아니고 상대 주소를 푸는 기준으로만 보낸다
- 절대 주소 뒤에 한글 조사처럼 주소에 쓸 수 없는 글자가 바로 붙었으면 그 앞까지 자른 꼴과 붙은 꼴을 둘 다 보낸다. 한글 경로를 그대로 적은 주소는 붙은 꼴이 맞는 주소다
- 후보 하나는 `MAX_LINK_CHARS`(2,048)자까지, 한 호출은 `MAX_LINKS`(2,000)개까지다. 같은 후보는 한 번만 보낸다
- `web_extract` 는 비서가 인자 `urls` 에 적어 넣은 주소를 `typed` 로 따로 보낸다(`MAX_TYPED` 50개까지). 읽기 서비스에 따라 결과 항목의 `url` 이 넘어간 뒤의 최종 주소일 수 있어, Control Plane 이 적어 넣은 원래 주소도 찾은 주소에서 빼게 하려는 것이다
- 뽑기만 한다. 같은 주소인지, 상대 주소를 어떻게 푸는지, 받아도 되는지는 Control Plane 이 정한다
- `web_search`와 `web_extract`의 결과 글은 그대로 둔다. 주소와 결과 글은 로그에 남기지 않는다

`POST <플러그인 정책 주소의 마지막 조각을 found-links 로 바꾼 주소>` 로 보낸다. 인증은 profile 토큰이고 제한 시간은 5초다.

```json
{"_fos_ctx": {"v": 1, "session_id": "...", "root_session_id": "...", "tool_call_id": "...", "sig": "..."},
 "pages": [{"base": "https://shop.example.com/goods/1", "links": ["/img/a.jpg", "https://cdn.example.com/b.png"]}],
 "typed": ["https://shop.example.com/goods/1"]}
```

`_fos_ctx` 는 도구 이름 `found_links` 로 서명한다. 검색 결과처럼 기준 주소가 없으면 `base` 는 null 이다. `typed` 는 적어 넣은 주소가 있을 때만 붙는다.

1.18.0부터 `product_page_read`로 상품 페이지를 한 번 읽고 사진 후보만 결과에 담는다. 결과 hook은 사진의 출처(`product`, `og`, `body`), 주소, 크기 점수(`size`)를 페이지의 선택 칸 `images`에 보내고, 한 변이 200px 보다 작다고 알려진 본문 그림과 크기가 적히지 않았고 이름이나 `alt` 가 배지, 아이콘, 로고, 스프라이트인 본문 그림은 빼며, 주소를 `links`에도 담는다. 이동 전 주소인 `requested`는 `typed`로도 보낸다. 1.45.0부터 사진 주소는 https 전체 주소로 준다. 상대 주소는 페이지의 첫 `<base href>`로 풀고, 없으면 최종 페이지 주소로 푼다. 모델이 결과 카드의 `image`에 그대로 쓴다([결과 항목 사진](../../../docs/features/chat/result-photo/spec.md)의 DECISION9). http 사진 주소는 https로 바꾸고, https로 받을 수 없는 주소는 뺀다. 인자로 받은 http 상품 주소도 https로 바꿔 읽는다. 검색 결과가 http 주소를 주기도 한다. 원본 HTML은 도구 결과에 담지 않는다. 모델에 가는 결과의 사진 주소는 외부 데이터로 감싼다. 이 도구는 자기 toolset `fos-product-page`에 등록하고 웹 검색을 허락한 profile에서만 켜진다([Hermes 계약](../../docs/contract/settings-api.md#plugin-toolset-이름)의 "plugin toolset 이름"). 후보 형식과 받기는 [비서가 찾은 사진 기술 설계](../../../docs/features/chat/agent-found-image/design.md)의 "상품 페이지에서 대표 사진 고르기"에 있다.

무료 읽기 공급자의 순서와 실패 시 넘기는 조건, 공급자 사용량을 확인하는 방법은 [상품 페이지 읽기](../../../docs/features/chat/agent-found-image/flow.md#상품-페이지-읽기)에 있다.

| 응답 | fos-ctx 가 하는 일 |
| --- | --- |
| 204 | 없다 |
| 그 밖의 응답과 연결 실패 | 경고 로그에 상태 코드나 예외 종류만 남기고 넘어간다. 알릴 주소나 토큰, 맥락이 없을 때도 경고로 남긴다. 이 경로를 모르는 옛 Control Plane 은 인증 거절로 답한다 |

두 도구의 결과 모양은 [`settings-api.md`](../../docs/contract/settings-api.md#웹-도구의-결과) 의 "웹 도구의 결과" 가 갖고, `hermes/tests/contract/test_found_links_contract.py` 가 Hermes 소스와 대조한다.

### 승인 관문으로 가는 동작을 막는다

1.34.0 부터 Docker 실행 공간 안의 위험 명령과 승인 경로(`~/.ssh/config`, 셸 시작 파일) 쓰기는 Control Plane 도구 판정으로 넘긴다.
`get_terminal_scope()` 가 돌려주는 현재 실행 정책의 `TERMINAL_ENV` 가 `docker` 일 때만 적용한다. 정책이 없거나 거절된 상태면 실행 공간 밖의 판정을 따른다. 먼저 막는 호출은 Control Plane 을 부르지 않는다.
까닭과 Hermes 쪽 판정은 [`sandbox.md`](../../docs/contract/sandbox.md#execute_code-의-승인-판정) 의 "`execute_code` 의 승인 판정" 이 갖는다.

| 도구 | 막는 조건 | 모델이 받는 글 |
| --- | --- | --- |
| `terminal` | 명시한 비밀값 경로이거나 실행 공간 밖에서 Hermes 의 `detect_dangerous_command` 가 위험하다고 답한다. `command_allowlist` 는 보지 않는다 | `SECRET_PATH_MESSAGE`, `DANGEROUS_COMMAND_MESSAGE` |
| `write_file`, `patch` | 대상 경로 가운데 하나가 명시한 비밀값 경로이거나 실행 공간 밖에서 Hermes 의 `write_approval_key` 에 걸린다. 필요한 함수를 읽지 못하거나 판정하지 못해도 막는다 | `SECRET_PATH_MESSAGE`, `APPROVAL_WRITE_MESSAGE` |
| `computer_use` | 모든 호출 | `COMPUTER_USE_MESSAGE` |

판정 함수를 불러오지 못하거나 판정이 예외를 던지면 막는다. 예외 본문에 명령이나 경로가 섞일 수 있어 로그에는 종류만 남긴다.
판정은 `approval_guard.py` 가 갖는다.
Hermes 가 옮긴 모듈은 `moved_modules.py` 로 새 이름을 먼저 부르고, 새 이름이 없는 버전에서만 옛 이름을 쓴다. 옛 이름의 연결은 v0.27.0 에서 없어진다. fos-ctx 가 부르는 Hermes 이름의 목록은 `hermes/tests/hermes_contract.py` 의 `FOS_CTX_IMPORTS` 가 갖고, 소스 계약 테스트가 정의까지 따라간다.
`patch` 호출에 패치 본문(`patch`)이 있으면 `mode` 와 상관없이 머리줄의 경로를 검사한다. Hermes v0.23.6 부터는 `mode` 를 도구 인자에서 빼고 인자의 모양으로 편집 종류를 정하기 때문이다.
예외로 `path` 나 `old_string` 이 본문과 함께 오면 Hermes 는 `mode` 로 고르고, `mode` 가 없으면 거절한다. plugin 은 그때도 본문의 머리줄 경로를 검사한다.

### 도구 판정

사건 실행 트리의 위험한 도구 호출을 막는다(fos-assistant [ADR-20261105 / event-watch](../../../docs/adr/ADR-20261105-event-watch.md)). Hermes 는 실행마다 toolset 을 줄이지 못해서 호출마다 묻는다. 이 절이 도구 판정 계약의 정본이다. 판정 순서는 [사건 감지 설계](../../../docs/features/proactive/proactive/design.md) 의 「사건 실행의 도구 판정」 이 갖는다.
사람이 없는 실행이라는 까닭으로 `image_generate` 를 막지 않는다(fos-assistant [그림 만들기의 정한 규칙](../../../docs/features/chat/generated-image/README.md#정한-규칙)).

**묻지 않는 도구.** 플러그인 도구(플러그인 정책이 판정), Control Plane MCP 도구(서명), 첨부 원본 도구, `skill_manage`(늘 막음), 그리고 안전 목록 `SAFE_TOOLS` 다. 안전 목록은 `web_search`, `web_extract`, `vision_analyze`, `skills_list`, `skill_view`, `todo_list`, `tool_search`, `tool_describe` 이고, `vision_analyze` 는 `image_url` 이 HTTP(S) 나 이미지 data URL 일 때만 든다. 그 밖은 내장 도구, 붙지 않은 MCP 서버의 도구, 다른 plugin 의 도구를 가리지 않고 묻는다.

**바깥에 닿는 안전 목록 도구는 session 마다 한 번 묻는다(1.29.0 부터).** `web_search`, `web_extract`, 원격 이미지의 `vision_analyze`(`OUTWARD_TOOLS`)는 그 session 에서 처음 부를 때 같은 질의로 묻고, `allow` 를 받으면 그 session 동안 기억해 다시 묻지 않는다. 막는 답, 오류(404 포함), 토큰과 주소 없음은 막고 기억하지 않는다. 이 질의는 도구 호출 번호 앞에 `outward:`(`OUTWARD_CALL_PREFIX`)를 붙여 서명한다. 같은 이름이라도 안전 목록 밖의 호출(로컬 이미지를 읽는 `vision_analyze`)은 접두사 없이 보통 판정을 받는다. Control Plane 은 접두사가 있는 질의만 다른 판정보다 앞에서 따로 답해 사용자 프로필을 처음 나누는 실행(실행을 풀지 못했으면 그 profile 에서 하루 기억 정리나 프로필 처음 나누기가 도는 동안)만 막는다. 그 실행은 입력으로 받은 글만 보고 답하므로 바깥 글을 읽거나 바깥 주소로 요청을 보내는 길을 남기지 않는다(fos-assistant [기억 저장 기준 설계](../../../docs/features/memory/memory-capture-rules/design.md) 의 "하루 정리 실행").

**도구 없이 답하는 판단 실행은 안전 목록 도구까지 막는다(1.46.0 부터).** session 이 `scheduled-write-judge-` 로 시작하면 묻지 않고 막는다. 예약 작업의 지시만 보고 [시킨 쓰기](../../../docs/features/proactive/scheduled-write-permission/design.md#시킨-쓰기-읽기)를 고르는 실행이다. 1.48.0 부터 `money-judge-` 로 시작하는 session 도 막는다. 화면 글을 읽고 [구매 단추](../../../docs/features/connectors/money-screen-judgment/spec.md#승인-전의-구매-단추)를 다시 보는 실행이다. 앞머리의 원본은 backend 의 `RunSession` 이고 `test_tool_guard_contract.py` 가 둘을 대조한다.

**코드 실행 안의 호출도 session 으로 권한을 확인한다.** `hermes/tests/contract/test_tool_guard_contract.py` 가 두 호출 지점(`execute_code` 의 RPC, 상주 kernel)의 식별 칸을 고정한다. 안전 목록 밖 호출에 session 이 없으면 막는다.

| hook 이 받는 것 | fos-ctx |
| --- | --- |
| `session_id` 는 있고 `tool_call_id` 가 없다 | `code-exec:` 뒤에 무작위 16진수 32자를 붙인 번호를 `tool_call_id` 자리에 넣어 묻는다. 보통 대화에서는 통과하고 사건 실행 트리에서는 막힌다. Control Plane 은 이 번호를 서명 확인에만 쓴다 |

| 칸 | 값 |
| --- | --- |
| 주소 | `FOS_CTX_POLICY_URL` 의 마지막 경로 조각을 `tool-guard` 로 바꾼 것(`/internal/hermes/tool-guard`). http(s) 가 아니거나 없으면 묻지 않고 막는다 |
| 인증 | `Authorization: Bearer <그 profile 의 MCP 토큰>`. 토큰이 없으면 묻지 않고 막는다 |
| 본문 | `{"v": 1, "root_session_id", "session_id", "tool_call_id", "hermes_tool", "sig"}`. 셸 계열 이름(`SHELL_TOOLS`: `terminal`, `process_manage`, `read_file`, `write_file`, `patch`, `search_files`, `execute_code`)은 `"v": 2` 이고 인자를 한 번 직렬화한 글 `args` 를 더한다(1.25.0 부터). 그 글이 UTF-8 64 KiB(`SHELL_ARGS_MAX_BYTES`)를 넘으면 글자 중간을 자르지 않은 앞부분만 `args` 에 넣고 전체 바이트 수 `args_bytes` 와 전체 SHA-256 `args_sha256` 을 더한다. 셸 밖 도구는 인자를 보내지 않는다. Control Plane 은 작업 기록에 남기는 셸 이름(`terminal`, `process_manage`, `write_file`, `patch`, `execute_code`)의 v1 질의를 막는다 |
| 서명할 글 | v1 은 `v1-tool-guard`, `hermes_tool`, 루트 session, session, `tool_call_id` 를 `\n` 하나로 이은 UTF-8. v2 는 첫 줄이 `v2-tool-guard` 이고 뒤에 보낸 `args` 글의 SHA-256, `args_bytes`, `args_sha256` 을 더한다. 자르지 않았으면 뒤 둘은 빈 글이다. key 는 `_fos_ctx` 와 같다 |
| 인자의 쓰임 | 판정은 session 과 도구 이름으로만 한다. Control Plane 은 허용하는 셸 명령과 파일 쓰기의 작업 기록 원문으로만 쓴다(fos-assistant [ADR-20261203 / work-log](../../../docs/adr/ADR-20261203-work-log.md)). Control Plane 이 v2 를 받는 이미지가 배포된 뒤에 이 버전을 배포한다. 옛 Control Plane 은 v2 를 403 으로 거절해 셸이 모두 막힌다 |
| 답 | 200 의 `{"decision": "allow"}` 면 통과한다. `allow` 는 `modelTier` 와 `modelLabel` 을 더 가질 수 있다. 200 의 `{"decision": "block", "message"}` 이고 글이 있으면 그 글로 막는다 |
| 그 밖의 답(404 포함) | 정해 둔 글(`GUARD_BLOCK_MESSAGE`)로 막는다 |
| 제한 시간 | 시도마다 `POLICY_TIMEOUT`. 연결 실패, 시간 초과, 5xx 에만 같은 판정을 한 번 더 묻고, 판정이 없으면 막는다 |
| 예외 | 어떤 예외든 잡아 정해 둔 글로 막는다. 토큰, 서명, 응답 본문은 로그에 남기지 않는다 |

1.49.0 부터 `terminal` 명령에 정확히 `--run-model "$FOS_RUN_MODEL"` 이 있으면 그 자리를 `--run-model "<단계>:<이름>"` 으로 바꾼다. 줄을 더하지 않고 환경 변수로 남기지 않는다. 값은 영문, 숫자, 한글, 빈칸, 점, 콜론, 밑줄, 빼기, 빗금만 남기고 큰따옴표로 감싼다. `modelTier` 가 없거나 비면 `""` 이고, 단계만 있으면 `"단계:"` 다. `--run-model` 과 빈칸 하나가 없는 자리는 그대로 둔다.

heredoc 이나 문자열 안에 이 인자 전체를 그대로 적으면 그것도 바뀐다. 이 값은 다시 분석할지와 표시에만 쓰므로 그 한계를 받아들인다. 권한이나 비용에는 쓰지 않는다. 물어 허용된 명령만 작업 기록에 남고, 그 기록은 자리를 바꾸기 전의 명령이다.

확인 값: key `2ce07fe9da9032a6ba2d14ea44adf290f530110a4b5d2ed67bb72384342abf8b`, 도구 `terminal`, 루트 `fos-root-1`, session `fos-session-1`, 호출 `call_1` 의 서명은 `86882b9f368c2edc9d538289b80f0568599e145642f89b357d5e1d2fefe17273` 다. backend 의 `ToolGuardEndpointTest` 도 같은 값을 쓴다. 같은 값에 v2 와 인자 글 `{"command":"ls"}` 를 더한 서명은 `92b4451461e2823ad0a57ff6090ccc1d658a5ac2ec28296ba28ff5f68b4e0523` 다. backend 의 `ShellWorkLogEndpointTest` 도 같은 값을 쓴다.

이 판정은 1.5.0 부터다. 대시보드의 설치 상태는 이 묶음의 `fos-ctx` 가 그 profile 에 깔려 있을 때 `tool_guard: true` 를 낸다. Control Plane 은 그 값이 참일 때만 사건 실행을 연다.

**서명은 그 profile 의 모델이 셸로 파일을 읽지 못하는 동안만 위조를 막는다.**
key 는 그 profile `.env` 의 MCP 토큰에서 나온다. terminal backend 가 `local` 이면 terminal 도구는 Hermes 프로세스의 사용자가 읽을 수 있는 파일을 모두 읽는다. docker 실행 공간이 적용된 profile 은 [실행 공간](../../docs/contract/sandbox.md) 이 갖는다. 스킬 앞머리의 비밀 요청 칸이 그 토큰을 실행 공간에 넣을 수 있어 올린 스킬과 플러그인 스킬은 그 칸을 거절한다.
셸을 여는 profile 의 목록은 운영 저장소의 live 검사가 소유한다.
그 목록에 Control Plane MCP 를 등록한 profile 을 더할 때는 이 제약을 함께 판단한다.

### 도구 기록을 보낸다

도구 호출 하나마다 걸린 시간과 실패한 도구의 오류와 인자를 Control Plane 의 실행 기록으로 보낸다(fos-assistant [실행 추적 설계](../../../docs/features/agent/run-trace/design.md)). 이 절이 기록 경로 계약의 정본이다. 1.19.0 부터다.

**hook 은 기다리지 않는다.** `post_tool_call` 은 기록을 메모리 대기열(1,000개)에 넣고 바로 돌아간다. 데몬 스레드 하나가 0.5초 모아 보내고, 실패하면 다시 보내지 않고 버린다. Hermes 는 profile 여럿을 한 프로세스에서 돌리므로, hook 안에서 토큰과 `state.db` 경로를 기록에 담고 보내는 스레드가 토큰마다 묶는다.

**결과는 보내지 않고, 인자는 실패한 도구만 보낸다.** 실패한 도구(`status` 가 `ok` 가 아닌 기록)는 오류 글과 함께 인자를 JSON 글로 `arguments` 에 담아 보내고 Control Plane 이 가린다. 1.32.0 부터다. 인자가 객체나 배열이 아니거나 JSON 으로 바꾸지 못하면 이 칸이 없다. 오류 글처럼 65,537자까지 보내고, 기록 여럿을 묶을 때 오류 글과 인자의 UTF-8 합이 256KB 를 넘지 않게 나눈다. 기록 하나가 그보다 크면 그 기록만 보낸다. 성공한 도구의 인자는 보내지 않는다.

**성공한 도구에서도 보내는 예외는 도구 설명 읽기의 이름 목록이다.** 1.31.0 부터다. `tool_describe` 기록에만 `names` 인자의 도구 이름을 `described_tool_names` 로 보낸다. Hermes 처럼 글 하나는 한 개짜리 목록으로 보고, 앞뒤 공백을 지우고 겹친 이름은 한 번만 둔다. 모델이 넣은 인자라 `[A-Za-z0-9_.:-]` 128자까지의 이름만 보내고 나머지 글은 버린다. 앞에서부터 10개(Hermes 가 한 번에 받는 수)까지 보낸다. 다른 도구의 기록에는 이 칸이 없다.

**성공한 MCP 도구의 기록에는 사람에게 넘기고 멈췄는지를 `handed_off` 로 보낸다.** 1.41.0 부터다. 플러그인은 연결 거절, 로그인, 보안문자에서 멈추면 오류가 아닌 결과를 내므로 `status` 만으로는 끝난 호출과 구분되지 않는다. 결과의 `status` 가 `HUMAN_ACTION_REQUIRED` 이거나 `handoff` 객체가 있으면 참이고, 로그인 안내(`[다시 로그인]`, `[로그인 카드]`)로 바뀐 결과도 참이다. 결과가 글이 아니거나, 두 글자(`HUMAN_ACTION_REQUIRED`, `handoff`) 가운데 하나가 있는데 65,536자를 넘거나 JSON 으로 풀 수 없으면 칸을 보내지 않는다. 참과 거짓만 보내고 결과 본문은 보내지 않는다. Control Plane 은 이 칸이 거짓일 때만 연결의 [마지막 사용 시각](../../../docs/features/connectors/connector/flow.md#마지막-사용-시각)으로 센다. 칸이 없으면 끝났는지 알 수 없어 세지 않으므로, 이 버전을 올리기 전에는 대화의 사용 시각이 남지 않는다. 플러그인 쓰기의 작업 기록도 이 칸이 거짓일 때만 완료로 적고, 참이거나 없으면 결과 모름으로 적는다.

**그 밖에 결과는 오류 종류를 고를 때만 본다.** 1.20.0 부터다. Hermes 는 결과로 판정한 실패의 종류를 모두 `tool_error` 로 넘긴다. 그래서 종류가 비었거나 `tool_error` 이면 아래 칸에서 코드를 찾아 오류 종류로 보낸다. 코드는 영문자로 시작하는 64자까지의 `[A-Za-z0-9_.:-]` 만 받는다. 모양이 틀리면 Hermes 의 값을 그대로 둔다. 예외로 끝난 도구는 Hermes 가 예외 이름을 주므로 바꾸지 않는다.

| 도구 | 읽는 칸 |
| --- | --- |
| 등록 도구(Hermes 내장, fos-ctx 의 상품 페이지 읽기와 첨부 원본 조회 등) | 결과의 맨 위 `error_type` |
| Control Plane MCP 도구(`mcp__fos_assistant__`) | 결과의 `error` 가 JSON 객체 글이면 그 `code` 를 읽고, 해당 칸이 없으면 `status` 를 읽는다. 맡기기 실패는 `BUSY` 같은 코드를 주고, 브라우저 도구 실패는 `unavailable` 같은 상태를 줄 수 있다. 도구 판정처럼 이름 대응 파일을 먼저 보고, 그 파일의 플러그인 서버가 낸 도구이거나 파일을 읽지 못하면 읽지 않는다 |
| 플러그인 도구(이름 대응 파일의 서버가 낸 MCP 도구) | 1.22.0 부터다. 결과의 `error` 글(JSON, `<external-data>` 로 감쌌으면 그 안쪽)의 `code`, 없으면 `error.code`. 이름 대응의 그 서버 항목 `errors` 에 있는 코드일 때만 쓴다. 그 칸이 없는 옛 대응 파일이면 읽지 않는다 |
| 그 밖의 MCP 도구와 Hermes 연결 도구(`connectors__`) | 읽지 않는다. 외부 서비스의 글이고 오류 종류는 Control Plane 이 가리지 않는다 |

**Hermes 가 만든 정해진 프로토콜 오류 글은 도구와 상관없이 코드로 바꾼다.** 1.33.0 부터다. MCP 서버가 JSON-RPC 오류로 답하면 Hermes 는 결과를 `{"error": "MCP call failed: MCPError: Invalid params"}` 처럼 만든다. 이 글 전체가 정해 둔 모양과 같을 때만 `invalid_params` 로 보낸다. 다른 글이 붙으면 바꾸지 않는다. 옛 Control Plane 의 인자 오류가 이 길로 온다. 새 Control Plane 은 인자 오류를 `code` 가 `invalid_params` 인 `isError` 도구 결과로 주므로 위 표의 Control Plane 줄로 같은 코드가 남는다([MCP 흐름](../../../docs/features/platform/mcp/flow.md#인자-오류)).

Hermes 의 에이전트 루프는 `transform_tool_result` 를 먼저 돌리고 `post_tool_call` 을 부른다. 상품 페이지 읽기의 실패 글은 fos-ctx 가 쓴 글이라 감싸지 않는다. 감싸면 Hermes 가 결과를 JSON 으로 읽지 못해 오류 글이 일반 실패 표시(`error`)로 바뀐다.

| 칸 | 값 |
| --- | --- |
| 주소 | `FOS_CTX_POLICY_URL` 의 마지막 경로 조각을 `run-trace` 로 바꾼 것(`/internal/hermes/run-trace`). http(s) 가 아니거나 없으면 보내지 않는다 |
| 인증 | `Authorization: Bearer <그 profile 의 MCP 토큰>`. 토큰이 없으면 보내지 않는다 |
| 본문 | `{"v": 1, "records": [...]}`. 한 요청에 기록 100개, 오류 글과 인자 합 UTF-8 256KB 까지. 그보다 큰 기록 하나는 혼자 보낸다 |
| 기록 | `kind`(`"tool"`), `session_id`, `root_session_id`, `tool_call_id`(코드 실행 안의 호출처럼 없으면 빈 글), `tool_name`, `duration_ms`(0 이면 null), `status`, `error_type`, `error_message`(실패한 기록만, 65,537자까지), `ended_at`(초 단위 실수), `sig`. `tool_describe` 기록에는 `described_tool_names`(읽은 도구 이름 목록, 비면 빈 목록)가 더 붙는다. 성공한 MCP 도구의 기록에는 `handed_off`(참이나 거짓, 알 수 없으면 칸이 없다)가 더 붙는다 |
| 서명할 글 | `v1-run-trace`, `kind`, 루트 session, session, `tool_call_id` 를 `\n` 하나로 이은 UTF-8. key 는 `_fos_ctx` 와 같다 |
| 답 | 202 와 `{"accepted": n}`. 틀린 기록만 버린다. plugin 은 답을 읽지 않는다 |
| 제한 시간 | `SEND_TIMEOUT`(3초). 한 번만 보낸다 |
| 로그 | 실패 종류(`HTTP 404`, `URLError`)만 남기고 같은 실패는 60초에 한 번 남긴다. 토큰, 서명, 오류 글은 남기지 않는다 |

확인 값: key `2ce07fe9da9032a6ba2d14ea44adf290f530110a4b5d2ed67bb72384342abf8b`, 종류 `tool`, 루트 `fos-root-1`, session `fos-session-1`, 호출 `call_1` 의 서명은 `00838c8bbb3d1461b00deb843c093dc6ad9103c44211569433b6f9e74e283436` 다. backend 의 `RunTraceEndpointTest` 도 같은 값을 쓴다.

운영은 plugin 을 먼저 올린다. 옛 Control Plane 은 이 경로가 없어 404 를 돌려주고 plugin 은 기록을 버린다. 실행에는 영향이 없다.

### 평가의 모델 호출을 보낸다

시나리오와 묶음 평가의 루트 session은 `fos-quality-<품질 실행 UUID>-<session UUID>`를 쓴다. 내장 자식은 루트와 등록된 자기 session을 함께 보낸다. 압축으로 session이 바뀌면 전달된 session에서 원래 루트를 찾는다.

`POST /internal/hermes/quality-model-calls`는 기존 정책 주소와 같은 서버의 경로다. 순번은 `post_api_request`가 준 요청 ID마다 턴 안에서 하나를 정한다. `on_session_end`는 0번에 그 턴의 총수를 보낸다. 연결 실패나 서버 오류는 동일한 본문으로 한 번 더 보낸다. 서버는 저장했으면 204로 답한다.

본문은 `root_session_id`, `session_id`, `turn_id`(Hermes 턴 ID의 SHA-256), `observed_at`(그 턴의 첫 관측 시각, epoch 밀리초), `sequence`, `expected`, `sig`를 담는다. `expected`는 종료 수이고 호출은 null이다. 서명할 글은 `v1-quality-model-calls`와 본문 앞의 여섯 값을 줄바꿈으로 연결한 것이다. `expected`가 null이면 그 자리에 빈 줄을 둔다. HMAC-SHA256을 쓰고 key와 Bearer 토큰은 도구 기록 전송과 같다. 모델 입력과 출력은 보내지 않는다.

### 모델 왕복을 보낸다

Control Plane 이 시작한 턴(루트 session 이 `fos-` 로 시작하고 API 로 들어온 턴)의 성공한 공급자 응답마다 걸린 시간과 토큰을 실행 기록으로 보낸다(fos-assistant [응답 시간 추이 설계](../../../docs/features/admin/response-time-trends/design.md) 의 "PR2에서 모델 왕복을 보낸다"). 이 절이 기록 경로 계약의 정본이다. 1.30.0 부터다.

**평가 집계와 같은 hook, 다른 기록이다.** `post_api_request` 와 `on_session_end` 가 위 "평가의 모델 호출을 보낸다" 의 순번 표를 함께 쓴다. 평가 집계는 그대로 동기로 보내고, 왕복 기록은 "도구 기록을 보낸다" 의 대기열과 보내는 스레드로 보낸다. hook 은 기다리지 않는다. 주소가 달라 도구 기록과 한 요청에 섞이지 않으므로, 이 경로가 없는 옛 Control Plane 이 거절해도 도구 기록은 그대로 간다.

**같은 요청 ID 는 한 번만 보낸다.** 순번은 턴 안에서 처음 본 요청 ID 마다 하나다. `on_session_end` 는 그 턴에서 본 고유 응답 수를 예상 수로 보낸다. 보내기에 성공한 수가 아니다. 제목 만들기, 압축 같은 보조 호출과 실패한 요청 시도는 이 hook 에 오지 않는다.

**되돌아보기의 호출은 보내지 않는다.** Hermes 는 답을 끝낸 뒤 같은 session 으로 대화를 돌아보는 턴을 혼자 돌린다. 사용자가 시킨 답이 아니라서 답의 금액과 하루 한도에 넣지 않는다(사용자 결정 2026-12-24). `agent.turn_facade.detached_fork_origin()` 이 `background_review` 인 턴은 왕복과 종료 표식, 평가 집계를 모두 건너뛴다. 이 턴은 [profile 설정으로 끈다](../../docs/contract/settings-api.md#대화-뒤의-되돌아보기). 설정을 읽지 못하면 Hermes 가 켜므로 건너뛰기는 그대로 둔다.

**session 은 실제로 모델을 부른 session 이다.** 최상위 턴은 루트 session 이고, 압축으로 session 이 바뀌어도 원래 루트를 쓴다. Hermes 내장 하위 에이전트는 루트와 자기 session 을 보낸다. 루트는 hook 안에서 정하고 서명도 hook 안에서 붙인다.

| 칸 | 값 |
| --- | --- |
| 주소 | 도구 기록과 같은 서버의 `/internal/hermes/model-trace`. 주소와 토큰이 없으면 보내지 않는다 |
| 본문 | `{"v": 1, "records": [...]}`. 한 요청에 기록 100개까지 |
| 왕복 기록 | `kind` `"model_call"`, `root_session_id`, `session_id`, `turn_id`(Hermes 턴 ID 의 SHA-256), `request_id`(요청 ID 의 SHA-256), `sequence`(1부터), `started_at`, `ended_at`(epoch 밀리초), `duration_ms`, `input_tokens`, `output_tokens`, `cache_read_tokens`, `reasoning_tokens`, `cache_write_tokens`, `describe_calls`, `expected`(null), `sig` |
| 종료 표식 | `kind` `"model_turn_end"`, `request_id`, `sequence`, `ended_at`, `duration_ms`, 토큰 칸과 `describe_calls` 는 null, `started_at` 은 그 턴을 처음 본 시각, `expected` 는 고유 응답 수(0 도 보낸다) |
| 토큰 | `input_tokens` 는 Hermes 사용량 요약의 `prompt_tokens`(캐시 읽기와 쓰기를 더한 전체 입력), `output_tokens` 는 `output_tokens` 다. 사용량이 없으면 null |
| 캐시 읽기 | 양수는 그대로 보낸다. 0 은 아래 표의 공급자와 API 모드일 때만 0 이고, 그 밖은 null(모름)이다 |
| 추론, 캐시 쓰기 | 사용량 요약의 `reasoning_tokens` 와 `cache_write_tokens` 다. 0 은 캐시 읽기와 같은 규칙으로 다룬다. 1.40.0 부터다 |
| 도구 설명 읽기 | `describe_calls` 는 그 응답이 부른 `tool_describe` 수다. hook 이 응답을 넘기지 않으면 null 이다. 도구 이름만 세고 인자는 읽지 않는다. 1.40.0 부터다 |
| 서명할 글 | `v1-model-trace` 다음에 `kind`, `root_session_id`, `session_id`, `turn_id`, `request_id`, `sequence`, `started_at`, `ended_at`, `duration_ms`, `input_tokens`, `output_tokens`, `cache_read_tokens`, `reasoning_tokens`, `cache_write_tokens`, `describe_calls`, `expected` 를 이 순서로 `\n` 하나로 이은 UTF-8. null 은 빈 글이다. HMAC-SHA256 이고 key 는 `_fos_ctx` 와 같다 |
| 답, 제한 시간, 로그 | 도구 기록과 같다. 202 를 받고, 한 번만 보내며, 실패 종류와 건수만 남긴다 |

Hermes 는 공급자가 캐시 읽기, 캐시 쓰기, 추론 토큰을 보고하지 않아도 0 으로 정규화한다. 그래서 0 을 믿는 조합은 `model_calls.py` 의 `ZERO_CACHE_READ_ROUTES`, `ZERO_CACHE_WRITE_ROUTES`, `ZERO_REASONING_ROUTES` 에 두고, 중계 공급자는 같은 API 모드여도 넣지 않는다. 조합을 늘리려면 그 공급자의 미적중, 적중 응답을 본뜬 테스트를 함께 더한다.

| 공급자 | API 모드 | 0 을 믿는 칸과 근거 |
| --- | --- | --- |
| `anthropic` | `anthropic_messages` | 캐시 읽기와 쓰기. Anthropic Messages 가 `cache_read_input_tokens` 와 `cache_creation_input_tokens` 에 0 도 적는다 |
| `openai-codex` | `codex_responses` | 캐시 읽기와 추론. OpenAI Responses 가 `input_tokens_details.cached_tokens` 와 `output_tokens_details.reasoning_tokens` 에 0 도 적는다 |

모델 입력과 출력, 요청과 턴의 원래 ID, 공급자 이름은 보내지 않는다.

확인 값: key `2ce07fe9da9032a6ba2d14ea44adf290f530110a4b5d2ed67bb72384342abf8b`, 종류 `model_call`, 루트 `fos-root-1`, session `fos-session-1`, `turn_id` 는 `a` 64개, `request_id` 는 `b` 64개, 순번 2, 시작 `1765000000000`, 끝 `1765000001500`, 길이 1500, 입력 1200, 출력 80, 캐시 읽기 0, 추론 30, 캐시 쓰기 0, 도구 설명 읽기 1, 예상 수 null 의 서명은 `7e58dafa1750ee8d8083f262b6334d0422ec68d26cfb12d92ccd5749905cb3ce` 다. backend 의 `ModelTraceEndpointTest` 도 같은 값을 쓴다.

운영은 Control Plane 과 스키마를 먼저 올린 뒤 plugin 을 올린다. 거꾸로 올리면 옛 Control Plane 이 이 경로에 404 를 돌려주고 plugin 은 기록을 버린다. 실행과 도구 기록, 평가 집계에는 영향이 없다. 서명할 칸이 늘어난 1.40.0 은 Control Plane 과 버전이 맞지 않는 동안 서명이 틀려 왕복 기록만 버려진다.

### 표준 출력 로그

운영 로그 수집기는 컨테이너 표준 출력만 모은다. gateway 는 한 프로세스가 모든 profile 을 처리하고 `-v` 없이 돌면 표준 출력에 WARNING 이상만 낸다. 1.21.0 부터 fos-ctx 가 그 handler 를 바꾼다. 구현은 `stdout_log.py` 다.

- **INFO 로 내린다.** root 에 붙은 정확히 `logging.StreamHandler` 타입인 handler 가 WARNING 이면 INFO 로 내린다. 이미 INFO 이하면 그대로 둔다. 파일 handler 와 profile 의 `logs/` 파일은 바꾸지 않는다
- **줄 앞에 profile 이름을 붙인다.** `[profile=<이름>] <Hermes 의 원래 줄>` 이다. 이름은 Hermes 의 record factory 가 담는 `record.hermes_home` 이 `<root>/profiles/<이름>` 이면 그 이름, root home 이면 `default`, 칸이 없으면 `-` 다. 가리기(redact)는 원래 formatter 가 그대로 한다
- **대화 내용을 찍는 로거는 WARNING 이상만 낸다.** `QUIET_INFO_LOGGERS` 의 로거(사용자 글 앞부분, 실패한 도구의 결과, 예약 작업 지시, 그림 설명, 검색어, 읽은 페이지 주소, MCP 서버가 사용자에게 입력을 요청하는 글을 INFO 로 찍는 로거)는 이 handler 에서 WARNING 미만을 뺀다. MCP 로거는 연결 기록과 한 이름을 써서, MCP 가 붙었다는 INFO 줄도 표준 출력에서 빠지고 연결 실패 경고는 남는다. 파일 로그에는 그대로 남는다. 목록 밖 로거가 INFO 로 대화 내용을 찍으면 표준 출력에 나간다
- 수준을 내리는 일과 로거를 빼는 일은 한 번에 하고 handler 에 표시를 남겨 다시 적재해도 두 번 감싸지 않는다

plugin 이 gateway 의 로깅 설정보다 먼저 적재되면 바꿀 handler 가 없다. 그래서 `register` 와 매 `pre_tool_call`, `model_turn_diagnostic` 을 남기기 직전에 다시 본다. 바꾸기 전까지 표준 출력은 Hermes 기본인 WARNING 이다.
Hermes 를 올릴 때 볼 지점은 `hermes/tests/hermes_contract.py` 의 `STDOUT_LOG_*` 가 갖는다.

1.49.1 부터 `api_request_error` 가 알려 준 분류된 오류를 모아 `on_session_end` 에서 `model_turn_diagnostic` 을 한 줄 남긴다. API 서버 턴에서 오류를 겪은 경우와 Hermes 가 공급자 실패로 턴을 닫은 경우만 남긴다. 되돌아보기는 부모와 같은 플랫폼과 session 을 쓰므로 기존 `detached_fork_origin()` 표시로 오류·종료 진단 모두 제외한다. `outcome` 은 Hermes 의 종료 훅 값으로 정한 `completed`, `failed`, `interrupted`, `unknown` 이다. 오류가 있었어도 `completed` 면 복구된 턴이다. `observed_api_errors` 는 받은 오류 훅 수이며 내부 전송 재시도의 전체 수가 아니다. 마지막 상태 코드·닫힌 오류 분류·재시도 횟수와 여부, 실패로 끝난 경우의 종료 훅 분류·횟수만 남긴다. 턴 ID 는 모델 왕복과 같은 해시로 남기며 원래 ID, 공급자 주소, 오류 글, 요청, 응답, 인증 값은 남기지 않는다. 오류를 겪었지만 종료 훅이 오지 않은 턴은 최대 1,024개까지 메모리에 남다가 오래된 것부터 버린다. 이 줄로 Control Plane 의 업무 성공, 재시도, 비용 집계와 알림을 바꾸지 않는다. 대화방 요약은 대화와 같은 Hermes session 으로 부르므로 이 줄의 종류만 보고 대화 실행 실패로 세지 않는다. Control Plane 의 대화방 요약 로그와 별도 실행 상태를 본다.

### provider 등록 확인에 답한다

대시보드 plugin 은 gateway 와 다른 프로세스라, gateway 가 profile 의 provider 플러그인을 등록해 두었는지 보지 못한다. 1.36.0 부터 fos-ctx 가 gateway 안에서 읽어 파일로 답한다. 구현은 `provider_check.py` 이고, 묻는 쪽은 `dashboard-profile-api/provider_loading.py` 다.

| 파일(profile 폴더 바로 아래, 권한 0600) | 쓰는 쪽 | 내용 |
| --- | --- | --- |
| `.fos-provider-check.request.json` | 대시보드 plugin | `{id, provider, changed}`. `id` 는 요청마다 새로 만드는 번호, `changed` 는 플러그인이나 설정을 갓 바꿨는가다 |
| `.fos-provider-check.answer.json` | fos-ctx | `{id, registered}`. 받은 직후에는 `registered` 가 `null` 이고, 판정이 끝나면 참이나 거짓이다 |

- 토큰, 사용자 내용, 경로는 넣지 않는다. 두 파일은 묻는 쪽이 끝날 때 지운다
- 등록이 비어 있으면 0.5초 뒤에 한 번 더 보고, 두 번 모두 비었을 때만 거짓으로 답한다. 다른 스레드가 읽는 도중에는 잠깐 비기 때문이다
- `changed` 면 폴더를 바로 다시 훑게 하고, Hermes 가 다시 훑기를 그만두는 3.3초 뒤에도 등록이 남아 있을 때만 참으로 답한다. 보는 동안 등록이 사라졌다 돌아오거나 새 등록으로 바뀌면 앞서 본 것을 버리고 처음부터 다시 본다. Hermes 의 `registry_generation` 은 모든 profile 이 함께 써서 다른 profile 의 저장에도 바뀌므로, 그 profile 의 등록 객체가 바뀌었는지로 본다
- gateway 가 아닌 프로세스는 답하지 않는다. 옛 fos-ctx 면 답이 없고, 묻는 쪽은 "모름" 으로 다룬다
- 요청이 없을 때는 profile 마다 데몬 스레드 하나가 1초에 한 번 요청 파일의 `stat` 을 부른다. profile 50개에서 CPU 한 개의 약 1% 를 썼다(2026-12-23 실측). 대화 실행의 스레드와 이벤트 루프는 쓰지 않는다
- profile 폴더가 지워지면 그 스레드는 끝난다. Hermes 는 profile 을 지울 때 plugin 의 정리 함수를 부르지 않는다

Hermes 를 올릴 때 볼 지점은 `hermes/tests/hermes_contract.py` 의 `PROVIDER_CHECK_*` 가 갖는다.

## _fos_ctx 와 session 등록

Hermes 의 MCP 도구 호출에 실행을 가리키는 값을 싣는 방법과 그 근거가 된 Hermes 동작을 갖는다.
profile 플러그인이 붙이는 `_fos_ctx` 의 서명 계약과 하위 에이전트 session 등록 계약이 여기 있다.
Control Plane 이 그 값으로 요청자를 정하는 순서는 [`docs/features/platform/mcp/flow.md`](../../../docs/features/platform/mcp/flow.md) 가 갖는다.

### 하위 에이전트에 사진을 넘길 때

`delegate_task` 의 `images` 와 `tasks[].images` 에는 HTTP(S) 주소와 `data:image/` URL 만 받는다.
로컬 절대·상대 경로와 `file:` 주소, 잘못된 목록은 `pre_tool_call` 에서 비지 않은 안내와 함께 막는다.
이미지 없는 호출은 그대로 통과한다. Hermes 의 자식 이미지 전달은 Docker 설정과 관계없이 호스트 파일을
직접 읽기 때문에 사용자별 첨부 mount 만으로는 막을 수 없다. 결정은 [ADR-091](../../../docs/adr/ADR-091-사진-첨부는-사용자별로-저장하고-실행-공간에는-그-사용자만-붙인다.md) 이 갖는다.

이 제한은 새 판 `fos-ctx` 가 켜진 profile 에만 적용된다. 기존 일반 profile 도 파일을 갱신하고 gateway 에서
다시 읽어야 하며, 플러그인은 재설치 때 갱신된다. hook 이 꺼진 profile 은 막지 못한다.

### Control Plane 의 MCP 도구로 다른 실행을 부를 때

`memory_read` 를 두고 있는 그 자리에 실행을 시작하는 도구를 하나 더 두는 구조가 기대는 Hermes 동작이다.

#### 도구 호출에는 실행을 가리키는 값이 없다

`tools/call` 요청에는 우리가 설정에 적은 `Authorization` 헤더와 MCP 규약 헤더만 실린다.
`params._meta` 는 빈 객체다.

**도구가 아는 것은 어느 profile 이 불렀는지까지다.** 어느 실행에서 왔는지는 오지 않는다.
그러므로 이 경로로 만든 실행을 부모 `agent_execution` 에 잇는 값은 우리가 만들어야 한다.

#### 부모 실행을 잇는 방법

경로의 근거는 v1.0.8 소스이고, 실측은 v0.21.5(`v2026.9.24`) 격리 환경에서 했다. 결정은 [ADR-031](../../../backend/docs/adr/ADR-031-mcp-호출의-부모-실행은-profile-플러그인이-서명한-루트-session-으로-찾는다.md) 에 있다.

**MCP 호출에 run 맥락을 실을 수 있는 공개 경로는 profile 플러그인의 `pre_tool_call` hook 하나다.**

| 경로 | 쓸 수 있나 | 근거 |
| --- | --- | --- |
| `tools/call` 의 `_meta`, HTTP 헤더 | 없다 | 도구 호출은 `tools/mcp/handlers.py` 의 `_call_tool_answering_input` 한 곳이고 `meta` 를 넘기지 않는다. 헤더는 연결할 때 한 번 정해진다(`tools/mcp/transport.py`) |
| `Mcp-Session-Id` | 없다 | 연결 하나의 값이다. 연결은 profile 당 하나를 모든 run 과 하위 에이전트가 함께 쓴다(`tools/mcp/models.py` 의 `_server_key`) |
| 설정의 `${VAR}` | 없다 | 설정을 읽을 때 한 번만 푼다(`tools/mcp/transport.py` 의 `_interpolate_env_vars`) |
| `/v1/runs` 본문 | 없다 | `provider`, `model`, `model_options` 만 agent 에 가고 LLM 요청에만 쓰인다 |
| `pre_tool_call` hook | 된다 | hook 은 `tool_name`, `args`, `task_id`, `session_id`, `tool_call_id` 를 받고 `{"action": "modify", "args": {...}}` 로 인자를 덮어쓴다(`hermes_cli/plugins.py`, `agent/tool_executor.py`) |

실측한 것이다.

| 확인 | 결과 |
| --- | --- |
| hook 이 넣은 키가 MCP `arguments` 에 도착한다 | 도착한다. 다만 Hermes 는 루트가 `additionalProperties: false`인 도구의 선언되지 않은 키를 호출 전에 거절하므로, Control Plane 카탈로그는 루트의 이 제한을 제거한다([입력 스키마 계약](../../docs/contract/tool-hooks.md#mcp-입력-스키마와-실행-맥락)) |
| 모델이 같은 키를 넣었을 때 | hook 의 값이 이긴다 |
| hook 에서 그 profile 의 비밀값 읽기 | `get_secret` 으로 scope 오류 없이 읽힌다 |
| 같은 profile 에서 run 둘을 동시에 | 호출마다 자기 run 의 session 이 붙고 섞이지 않는다 |
| `/v1/runs` 에 Hermes 가 모르는 `session_id` 를 준 첫 run | 그 id 로 session 이 생긴다. 같은 id 로 보낸 다음 run 이 이어진다 |
| `delegate_task` 하위 에이전트의 호출 | session id 가 부모와 다르다. 하위 session 은 `parent_session_id` 로 부모를 가리킨다 |
| 압축 | 기본값 `compression.in_place: true` 에서는 session 이 바뀌지 않는다. `false` 이면 run 도중 새 session 으로 바뀐다 |
| `parent_session_id` 사슬을 따라 처음 session 찾기 | 1ms 미만. 하위 에이전트와 압축 교체 모두 처음 session 에 닿는다 |

그래서 hook 이 서명하는 값은 그 호출의 session 이 아니라 **사슬의 처음 session(루트 session)** 이다.

**플러그인은 profile 마다 둔다.** profile 디렉터리의 `plugins/` 에 두고 그 profile 설정에서 켜야 그 profile 의 호출에 붙는다. plugin 원본은 이 저장소의 [`hermes/plugins/fos-ctx/`](.) 에 있고, 대시보드 plugin 이 새 profile 을 만들 때 그 profile 로 복사한다.

**hook 이 끼우지 못한 호출도 서버에 도착한다.** 플러그인이 빠졌거나 hook 이 값을 돌려주지 않으면 원래 인자 그대로 간다. 그래서 서버는 서명이 없거나 틀린 호출을 거절한다. `memory_read`, `task_knowledge_read`, `task_knowledge_write`, `task_knowledge_result`, `artifact_write`, `follow_up_propose`, `memory_remember`, `list_media_observations`, `record_media_observation`, `content_draft_write`, `content_draft_read`, `content_draft_image`, `content_draft_preview`, `content_draft_save`, `agent_*` 가 모두 그렇다([ADR-032](../../../backend/docs/adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md)).

##### `_fos_ctx` 계약

hook 은 Control Plane MCP 의 모든 도구 인자에 `_fos_ctx` 를 덮어쓴다.

| 키 | 값 |
| --- | --- |
| `v` | `1` |
| `session_id` | 그 호출의 session |
| `root_session_id` | `parent_session_id` 사슬의 처음 session |
| `tool_call_id` | 그 도구 호출의 id. Hermes 의 재시도에도 같다 |
| `context_losses` | 그 session 의 모델이 앞에서 받은 글을 잃었을 수 있는 일의 횟수. 0 이상의 정수다. 1.42.0 부터 보낸다 |
| `sig` | 아래 서명의 소문자 16진수 |

서명은 HMAC-SHA256 이다.

- key 는 **그 profile 의 MCP 토큰을 SHA-256 한 값의 소문자 16진수 문자열**이다. 서버는 토큰의 원문 대신 이 해시를 저장하므로 같은 key 를 갖는다
- 서명할 글은 `v1`, 도구 이름(서버 쪽 이름. 예: `agent_delegate`), `root_session_id`, `session_id`, `tool_call_id` 를 이 순서로 줄바꿈(`\n`) 하나로 이은 것이다

인코딩은 아래와 같다. 플러그인도 같은 규칙으로 서명한다.

- HMAC key 는 64자 소문자 16진수 문자열의 **UTF-8 바이트**다. 16진수를 풀어 낸 32바이트가 아니다. 서명할 글도 UTF-8 이다
- `v` 는 JSON 숫자 `1` 이다. 문자열 `"1"` 은 거절한다
- `sig` 는 소문자 16진수 64자만 받는다. 대문자가 섞이면 거절한다
- 서명할 글에 도구 인자는 넣지 않는다
- `context_losses` 도 서명할 글에 넣지 않는다. 이전 서버가 서명을 그대로 확인하게 하려는 것이다. 서버는 화면 읽기의 안내문을 줄일지에만 쓰고 권한 판정에 쓰지 않는다. 값이 없거나 틀리면 안내문을 온전히 보낸다
- 횟수는 두 때에 오른다. Hermes 가 `post_compaction` hook 을 부를 때와, `browser_page_read` 의 `post_tool_call` 이 `ok` 가 아닌 `status`(`error`, `timeout`, `cancelled`, `blocked`)로 올 때다. 뒤의 것은 서버가 안내문을 돌려줬어도 연결이 끊기거나 제한 시간을 넘어 모델이 받지 못했을 수 있어서 센다. 연결이 쉬던 도구는 hook 에 이름이 `tool_call` 로 오므로 그때는 인자 안의 도구 이름을 본다
- `compression.in_place: true` 에서는 요약해도 session 이 바뀌지 않아 session 번호로는 알 수 없다

서명을 맞춰 보는 값이다. Python `hmac` 으로 계산했고 구현과 무관한 기대값이다. 토큰은 가짜 값이다.

| 항목 | 값 |
| --- | --- |
| 토큰 원문 | `test-mcp-token-0001` |
| key(토큰의 SHA-256 소문자 16진수) | `41ed73a34f34174ba0b6ded1b16cf4a085b6da45df0f711ccbeaf2a2bbc2a2ac` |
| 도구 이름 | `agent_delegate` |
| `root_session_id` | `fos-00000000-0000-4000-8000-000000000001` |
| `session_id` | `하위-세션-1` |
| `tool_call_id` | `call_0001` |
| 기대 `sig` | `b28a128dbb642aba7a8b4c35dcb237e2feb5a452305ec275909c32a00ae1b25b` |
| 같은 칸에 도구 이름만 `agent_status` 일 때 | `62109c6c99e7ed4638e4343f1e5b6b22a3f55dd974560916149986866c253236` |

서버는 모든 도구에서 `_fos_ctx` 로 요청자를 정한다. 서명을 확인한 뒤 보는 순서는 [`docs/features/platform/mcp/flow.md`](../../../docs/features/platform/mcp/flow.md#mcp-호출의-요청자를-정할-때) 의 "MCP 호출의 요청자를 정할 때" 가 갖는다.
도구 인자 검사에 넘기기 전에 `_fos_ctx` 는 떼어 낸다. 도구 규격이 그 키를 모르기 때문이다.
플러그인에 요구하는 동작이다. 서명할 수 없으면 `memory_read`, `task_knowledge_read`, `task_knowledge_write`, `task_knowledge_result`, `artifact_write`, `follow_up_propose`, `memory_remember`, `list_media_observations`, `record_media_observation`, `content_draft_write`, `content_draft_read`, `content_draft_image`, `content_draft_preview`, `content_draft_save`, `agent_*` 를 모두 Hermes 쪽에서 막는다. 플러그인은 이 저장소의 `hermes/plugins/fos-ctx/` 가 갖고 `hermes/plugins/fos-ctx/tests/test_fos_ctx.py` 가 그 동작을 검사한다. 다만 profile 에 실제로 설치되어 켜졌는지는 이 저장소가 확인하지 못한다. 그래서 서버도 서명이 없는 호출을 거절한다. 플러그인이 막지 못해도 서버에서 같은 조건으로 막힌다.

##### 호출은 profile 마다 하나씩 나간다

같은 profile 의 MCP 연결 하나가 `_rpc_lock` 으로 호출을 직렬로 보낸다(`tools/mcp/handlers.py`).
한 run 의 도구 호출이 오래 걸리면 같은 profile 의 다른 run 이 기다린다.
그래서 `agent_status` 는 저장된 값만 읽는다. `agent_delegate` 와 `agent_delegate_steps` 는 대화 turn 의 루트가 맡기면 `assistant.delegation.delegate-wait-max`(기본 2분)까지 결과(일이면 그 일의 모든 하위 작업)를 기다리고, 그동안 같은 profile 의 다른 MCP 호출이 기다린다. 사용자가 이 위험을 받아들였다([ADR-040](../../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md)). 맡은 실행(일이면 맡은 에이전트 가운데 하나)이 같은 profile 이면 기다리지 않는다.
예외는 먼저 살펴보기 트리의 `agent_status` 다. `wait_seconds` 를 주면 `assistant.delegation.status-wait-max`(기본 20초)까지 기다리고, 그동안 같은 profile 의 다른 MCP 호출이 기다린다. 살펴보기 트리가 아닌 호출은 `wait_seconds` 를 받아도 기다리지 않는다([`docs/features/agent/agent-skill/README.md`](../../../docs/features/agent/agent-skill/README.md)).

##### 재시도와 `tool_call_id`

Hermes 는 401 이면 다시 연결해 같은 인자로 한 번 더 보낸다. session 이 만료되면 읽기 전용 도구만 다시 보내고 쓰기 도구는 `outcome_uncertain` 으로 끝낸다.
hook 이 넣은 `tool_call_id` 는 인자에 들어 있어 다시 보낼 때도 같다. 그래서 **profile, 루트 session, 그 호출의 session, `tool_call_id`** 로 같은 위임을 두 번 만들지 않는 키를 계산한다.
`tool_call_id` 가 루트 아래 모든 session 에서 유일하다는 보장은 없다. 하위 에이전트마다 session 이 달라, session 을 빼면 다른 하위 에이전트의 같은 번호가 같은 위임으로 잘못 합쳐진다. 정의는 [ADR-032](../../../backend/docs/adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md) 에 있다.
JSON-RPC 의 `id` 는 연결마다 새로 매겨져 이 용도로 쓰지 않는다.
원고 생성은 모델의 새 호출에도 같은 의도를 알아볼 수 있도록 명시적 requestId를 함께 받는다.
plugin은 requestId를 만들거나 교체하지 않으며 같은 전송 재시도에서는 주어진 tool_call_id를 보존한다.
원고 본문과 requestId는 서명 v1 범위에 들어가지 않는다. 서버가 영속 대응과 최초 본문 지문을 따로 검사한다.

##### 공유 profile 에서 두 사용자의 호출을 실제로 확인하는 절차

가짜 Hermes 검사는 플러그인을 흉내 내므로, 실제 Hermes 와 실제 플러그인에서 한 번 더 확인한다.
환경과 실행 방법은 `fos-home-infra` 가 갖는다. 여기에는 무엇을 보고 무엇이 나와야 하는지만 적는다.

준비할 것이다.

- 고정한 Hermes(`hermes/tests/hermes_contract.py` 의 `HERMES_VERSION`)와 그 profile 에 켠 플러그인. 그 profile 을 가리키는 GROUP 에이전트 하나
- 그 profile 에 묶인 토큰. 사용자 A 와 B 가 각자 볼 수 있는 USER Memory 하나씩. 둘 다 제목만 싣는 색인 항목이다
- 플러그인의 `pre_tool_call` 이 받은 `session_id`, 사슬로 찾은 `root_session_id`, `tool_call_id` 를 로그에 남기게 한 상태. 서명과 토큰은 남기지 않는다

확인할 것이다.

| 순서 | 할 것 | 기대하는 것 |
| --- | --- | --- |
| 1 | A 와 B 가 각자 새 대화에서 같은 에이전트로 자기 Memory 본문을 묻는다. 두 run 이 겹쳐 돌게 한다 | 두 run 의 `root_session_id` 가 서로 다르고, 각자 그 대화의 `conversation.hermes_root_session_id` 와 같다 |
| 2 | 같은 두 run 의 `pre_tool_call` 로그를 본다 | 한 run 의 모든 호출에서 `root_session_id` 가 같다. 다른 run 의 값이 섞이지 않는다 |
| 3 | 두 답을 본다 | A 의 답에는 A 의 본문만, B 의 답에는 B 의 본문만 있다 |
| 4 | Control Plane 로그의 `memory read` 줄을 본다 | 호출마다 `userId` 가 그 run 의 실행 줄 `user_id` 와 같고 `executionId` 가 그 run 의 실행 줄이다 |
| 5 | A 가 `delegate_task` 를 쓰게 해 하위 에이전트가 `memory_read` 를 부르게 한다 | 하위 에이전트 호출의 `session_id` 는 부모와 다르고 `root_session_id` 는 A 의 대화 루트와 같다. 결과는 A 의 본문이다. 부모 run 이 끝난 뒤에 불러도 같다 |
| 6 | 플러그인을 끈 profile 에서 같은 질문을 한다 | `memory_read` 가 「호출 맥락을 확인할 수 없습니다」 로 끝나고 본문은 오지 않는다 |

1 과 2 가 어긋나면 서버 쪽 판정이 옳아도 사용자가 섞인다. 그때는 배포를 되돌리지 말고 그 profile 의 토큰 묶기를 미루고 원인을 조사한다.

#### 하위 에이전트는 부모 run 보다 오래 산다

v1.0.8 소스를 읽어 확인했다. 실제 실행으로 확인하는 절차는 아래 「하위 에이전트를 실제로 확인하는 절차」 에 있다.

| 확인한 것 | 근거 |
| --- | --- |
| 모델이 부르는 최상위 `delegate_task` 는 늘 background 로 요청된다. 깊이 1 이상의 오케스트레이터 자식이 부르면 동기다. 도구 규격의 `background` 인자는 무시한다 | [`run_agent.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/run_agent.py) 의 `_dispatch_delegate_task` |
| background 가 실제로 떨어져 나가는지는 `_resolve_async_wake_sid` 가 정한다. API server 는 비동기 전달을 지원하지 않지만, 그 run 이 session 이력으로 결과를 받는 run 이면 자식이 떨어져 나가고 결과는 다음 turn 을 위해 session 이력에 저장된다 | [`agent/subagents/batch.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/batch.py) 의 `_resolve_async_wake_sid` |
| `/v1/runs` 가 `conversation_history` 와 `previous_response_id` 없이 오면 session 이력으로 결과를 받는 run 이다 | [`gateway/platforms/api_server_runs.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/platforms/api_server_runs.py) 의 `session_history_delivery` |
| `subagent_start` hook 은 자식을 만드는 `_build_children` 안에서 부모 스레드가 부른다. 인자는 `parent_session_id`, `parent_turn_id`, `parent_subagent_id`, `child_session_id`, `child_subagent_id`, `child_role`, `child_goal` 이다 | [`agent/subagents/spawn.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/spawn.py) 의 `_build_child_agent` 끝. `_build_children` 이 자식마다 부른다 |
| 그 hook 은 제한 시간 목록에 없어 끝날 때까지 기다린다. 자식은 `_build_children` 이 모든 자식을 만든 뒤에야 `_run_batch` 로 돌기 시작한다 | [`hermes_cli/plugins_dispatch.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/plugins_dispatch.py) 의 `_HOOK_TIMEOUT_BOUNDED_HOOKS`, `delegate_task` 의 호출 순서 |
| hook 이 예외를 던져도 Hermes 는 삼키고 자식을 그대로 돌린다 | 같은 자리의 `_quiet("subagent_start hook invocation failed")` |
| 요약, 옛 도구 결과 비우기, 공급자가 한 압축이 끝날 때마다 관찰용 hook `post_compaction` 을 부른다. `session_id` 는 지금 대화를 가진 session 이고 `old_session_id` 는 압축으로 session 이 바뀌었을 때의 옛 번호다 | [`agent/compaction_events.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/compaction_events.py) 의 `fire_post_compaction` |

Control Plane 은 `/v1/runs` 에 `session_id` 만 보낸다. 그래서 **모델이 부른 하위 에이전트는 부모 FOS 실행이 끝난 뒤에도 돈다.**
부모 실행의 `RUNNING` 으로 요청자를 찾으면 그 뒤의 호출은 거절되거나 같은 대화의 다음 turn 에 붙는다.
그래서 하위 에이전트 session 은 만들어질 때 등록한다([ADR-037](../../../backend/docs/adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md)).

**등록이 첫 MCP 호출보다 먼저 끝나는 근거는 hook 이 동기라는 것이다.** 자식은 hook 이 돌아온 뒤에 시작하므로 자식의 첫 도구 호출은 등록 응답 뒤에 온다.
실제 실행에서 시각으로 한 번 더 확인한다. 등록이 늦거나 실패하면 그 자식의 호출은 거절된다. 추측으로 이어 붙이지 않는다.

추측과 확인하지 않은 것이다.

- 오케스트레이터 자식이 동기로 만든 자식도 같은 `_build_children` 을 지나므로 hook 이 불린다고 본다. 실제 실행으로 확인하지 않았다
- 하위 에이전트의 압축 교체는 자식의 `parent_session_id` 사슬을 늘린다고 본다. 교체된 하위 에이전트 session 은 등록이 없어 거절된다

##### 하위 에이전트 session 등록 계약

profile 플러그인이 `subagent_start` hook 에서 부른다. 모델 도구가 아니고 도구 목록에 나오지 않는다.

| 항목 | 값 |
| --- | --- |
| 경로 | `POST /internal/hermes/session-bindings/subagent` |
| 인증 | `Authorization: Bearer <그 profile 의 MCP 토큰>`. `/mcp` 와 같은 토큰이다. profile 이 빈 토큰은 인증에서 거절한다 |
| 본문 | JSON 객체. 아래 칸 |
| 제한 시간 | 플러그인이 짧게 둔다(예: 3초). 한 번만 다시 보낸다 |

| 칸 | 값 |
| --- | --- |
| `v` | JSON 정수 `1` |
| `parent_session_id` | hook 이 받은 `parent_session_id` |
| `parent_root_session_id` | `parent_session_id` 사슬의 처음 session. `pre_tool_call` 이 계산하는 루트와 같다 |
| `child_session_id` | hook 이 받은 `child_session_id` |
| `child_subagent_id` | hook 이 받은 값. 없으면 `null`. 서명하지 않고 로그에만 쓴다 |
| `parent_subagent_id` | hook 이 받은 값. 최상위 자식이면 `null`. 서명하지 않는다. 최상위 자식인지 정하는 데 쓴다 |
| `reports_stop` | 선택. 이 플러그인이 그 자식의 끝 소식(아래 「하위 에이전트 끝 소식 계약」)을 보내면 `true`. 없거나 `null` 이면 거짓이다. 서명하지 않는다 |
| `child_goal` | 선택. hook 이 받은 맡긴 일(`goal`). 없으면 `null`. 서명하지 않는다. 서버는 깨울 자식일 때만 앞 40자를 저장한다 |
| `sig` | 아래 서명의 소문자 16진수 64자 |

서명은 `_fos_ctx` 와 같은 HMAC-SHA256 이고 key 도 같다. 서명할 글만 다르다.

- key 는 그 profile 의 MCP 토큰을 SHA-256 한 소문자 16진수 64자 문자열의 **UTF-8 바이트**다
- 서명할 글은 `v1-subagent`, `parent_root_session_id`, `parent_session_id`, `child_session_id` 를 이 순서로 줄바꿈(`\n`) 하나로 이은 UTF-8 이다
- 첫 줄이 도구 이름 자리와 달라 `_fos_ctx` 서명을 등록 서명으로 쓸 수 없다

| 항목 | 값 |
| --- | --- |
| 토큰 원문 | `test-mcp-token-0001` |
| `parent_root_session_id` | `fos-00000000-0000-4000-8000-000000000001` |
| 최상위 자식: `parent_session_id` | `fos-00000000-0000-4000-8000-000000000001` |
| 최상위 자식: `child_session_id` | `하위-세션-1` |
| 최상위 자식의 기대 `sig` | `ba540b481d830453accd812c8610be8d9467a532d5ff3db891514dcfe3d0726b` |
| 중첩 자식: `parent_session_id` | `하위-세션-1` |
| 중첩 자식: `child_session_id` | `하위-세션-2` |
| 중첩 자식의 기대 `sig` | `5479a21f26ddeb337754d4fd86dd3a0e36e0ef1f6ff2cc879c0fd07da5d84485` |

서버는 서명을 확인한 뒤 같은 `child_session_id` 의 줄을 먼저 본다. 있고 루트와 부모가 요청과 같으면 부모를 풀지 않고 성공으로 답한다. 첫 응답을 잃고 다시 보내는 사이 부모 run 이 끝날 수 있어서다. 그 밖에는 부모를 푼다.

1. `(토큰의 profile, parent_session_id)` 등록이 있으면 그 origin 을 잇는다. 하위 에이전트의 하위 에이전트다
2. 없으면 `(토큰의 profile, parent_root_session_id)` 로 도는 실행 하나가 origin 이다. 최상위 session 이 만든 자식이고, 압축 교체된 최상위 session 이 만든 자식도 루트가 같아 여기 온다
3. 둘 다 없으면 거절한다

새로 저장할 때 끝 소식으로 부모 대화를 깨울 자식인지 한 번 정한다. `reports_stop` 이 참이고, 2 로 풀렸고 `parent_subagent_id` 가 비었고, origin 이 대화 에이전트의 대화 turn(먼저 살펴보기 대화와 `@` 맡김 turn 이 아님)일 때만 깨운다. 판정의 근거는 [에이전트 팀 설계](../../../docs/features/agent/agent-team/design.md) 의 「깨울 자식」 이다. 옛 플러그인의 등록은 깨우지 않는다.

| 응답 | 뜻 |
| --- | --- |
| `201` `{"result": "created"}` | 새로 등록했다 |
| `200` `{"result": "exists"}` | 같은 부모와 루트로, 또는 같은 origin 으로 이미 등록돼 있다. 다시 보낸 것으로 본다. 앞의 경우 부모를 다시 풀지 않는다 |
| `401` | 토큰이 없거나 모르는 토큰이거나 폐기됐거나 profile 이 빈 토큰이다. 사용자 JWT 로 불러도 같다. 본문이 없다 |
| `403` `{"code": "SESSION_BINDING_REJECTED"}` | JSON 이 아니거나 모양이 틀린 본문, 서명, 부모를 풀지 못함, session 값이 128자를 넘음, `child_session_id` 가 부모나 루트나 실행 줄이나 대화의 session 과 같음. 이유는 서버 로그에만 남는다 |
| `409` `{"code": "SESSION_BINDING_CONFLICT"}` | 그 `child_session_id` 가 다른 origin 으로 이미 등록돼 있다. 덮어쓰지 않는다 |

플러그인은 2xx 가 아니거나 연결하지 못하면 로그만 남기고 hook 을 돌려준다. 등록이 없는 하위 에이전트의 호출은 서버가 거절하므로 안전한 쪽으로 실패한다.
플러그인과 서버 모두 토큰, `sig`, 본문을 로그에 남기지 않는다.

##### 하위 에이전트 끝 소식 계약

profile 플러그인이 `subagent_stop` hook 에서 부른다. 등록 때 `reports_stop` 을 `true` 로 보낸 플러그인만 보낸다. Control Plane 은 이 소식으로 부모 대화의 다음 답을 연다([ADR-20261117 / native-delegation-wake](../../../docs/adr/ADR-20261117-native-delegation-wake.md)).
hook 은 결과 줄이 부모 session 에 남기 전에 불린다([`hermes/docs/contract/delegation.md`](../../docs/contract/delegation.md#하위-에이전트의-끝-hook-은-결과-줄보다-먼저-온다) "하위 에이전트의 끝 hook 은 결과 줄보다 먼저 온다").

| 항목 | 값 |
| --- | --- |
| 경로 | `POST /internal/hermes/session-bindings/subagent/stop` |
| 인증 | 등록과 같다 |
| 본문 | JSON 객체. 아래 칸 |
| 제한 시간 | 등록과 같다 |

| 칸 | 값 |
| --- | --- |
| `v` | JSON 정수 `1` |
| `parent_session_id`, `parent_root_session_id`, `child_session_id` | 등록과 같은 값 |
| `child_status` | hook 이 받은 `child_status`. 없으면 `null`. `completed` 가 아니면 서버가 실패로 본다 |
| `child_summary` | hook 이 받은 결과 글. 없으면 `null`. 서버가 위임 답과 같은 상한으로 자른다 |
| `sig` | 서명할 글의 첫 줄이 `v1-subagent-stop` 인 것 말고 등록과 같은 서명. 상태와 결과 글은 서명하지 않는다 |

| 항목 | 값 |
| --- | --- |
| 토큰 원문 | `test-mcp-token-0001` |
| `parent_root_session_id`, `parent_session_id` | `fos-00000000-0000-4000-8000-000000000001` |
| `child_session_id` | `하위-세션-1` |
| 기대 `sig` | `d59b3af5d4d924b380684c14de9f3736bfb5f5a04ed18982404e2a3f2568ebd0` |

| 응답 | 뜻 |
| --- | --- |
| `200` `{"result": "recorded"}` | 결과를 적었다 |
| `200` `{"result": "ignored"}` | 깨울 자식이 아니거나 이미 적었거나, 자식을 낳은 대화를 지운 뒤 온 소식이다. 같은 소식을 다시 보낸 것도 여기다 |
| `401` | 등록과 같다 |
| `403` `{"code": "SESSION_BINDING_REJECTED"}` | 모양이나 서명이 틀렸거나, 서명한 루트가 등록 줄의 루트와 다르다. 부모가 다른 것은 받는다. 등록 뒤 부모 session 이 압축으로 바뀔 수 있어서다 |
| `404` `{"code": "SESSION_BINDING_NOT_FOUND"}` | 그 자식의 등록 줄이 없다 |

플러그인은 2xx 가 아니거나 연결하지 못하면 로그만 남기고 hook 을 돌려준다. 그 자식은 1시간 뒤 기한 알림으로 끝난다. 결과는 결과 줄을 남기는 `default` profile 에서만 Hermes 이력에 남는다.
플러그인과 서버 모두 토큰, `sig`, 본문을 로그에 남기지 않는다.

##### 모든 토큰이 profile 에 묶여 있다

등록과 origin 판정, [위임](../../docs/contract/delegation.md#취소가-아래로-내려가지-않는다) 의 "취소가 아래로 내려가지 않는다" 가 적은 취소 차단은 토큰이 profile 을 증명하는 것을 전제로 한다.
`agent_token` 에는 사용자 칸이 없고, 폐기되지 않은 토큰은 늘 `profile_name` 을 갖는다. profile 이 빈 토큰은 `/mcp` 와 등록 경로 모두 인증에서 `401` 이다.

사용자 기준으로 발급하던 옛 토큰의 경로는 지웠다. 근거는 [ADR-032](../../../backend/docs/adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md) 에 있다.

##### 하위 에이전트를 실제로 확인하는 절차

환경과 실행 방법은 `fos-home-infra` 가 갖는다. 고정한 Hermes 버전(`hermes/tests/hermes_contract.py` 의 `HERMES_VERSION`)의 일회용 Hermes 에서 본다.

| 순서 | 할 것 | 기대하는 것 |
| --- | --- | --- |
| 1 | 플러그인이 `subagent_start` 를 받았는지 본다 | hook 이 불리고 `parent_session_id`, `child_session_id` 가 채워져 있다 |
| 2 | `delegate_task` 를 부르는 최상위 run 을 돌린다 | 부모 run 이 먼저 끝나고 자식은 계속 돈다 |
| 3 | 등록 응답 시각과 자식의 첫 도구 호출 시각을 로그로 남긴다 | 등록 응답이 먼저다 |
| 4 | 부모 run 이 끝난 뒤 자식이 `memory_read` 를 부른다 | origin 실행의 사용자의 본문이 온다 |
| 5 | `compression.in_place: false` 로 교체된 최상위 session 에서 자식을 만든다 | 등록 본문의 `parent_root_session_id` 가 원래 루트다 |
| 6 | 플러그인의 등록을 끈 채 자식이 `memory_read` 를 부른다 | 「호출 맥락을 확인할 수 없습니다」 로 끝난다 |
| 7 | 자식이 도는 동안 사용자가 부모 turn 을 중지하고, 그 뒤 자식이 `memory_read` 를 부른다 | origin 실행이 `CANCELLED` 이고 「호출 맥락을 확인할 수 없습니다」 로 끝난다 |
| 8 | 자식이 끝날 때 플러그인 로그를 본다 | `subagent_stop` 이 불리고 「하위 에이전트 끝 소식을 보냈다」 가 남는다. 결과 줄보다 먼저다 |

Hermes 를 올릴 때도 이 표를 다시 돌린다. `subagent_start` 가 사라지거나 인자 이름이 바뀌면 하위 에이전트의 MCP 호출이 모두 거절되고, `subagent_stop` 이 바뀌면 결과로 답이 열리지 않는다. 소스로 보는 검사는 `hermes/tests/contract/test_hermes_contract.py` 의 `test_subagent_hooks` 다.

### 바인딩 profile 의 판정

일반 에이전트의 profile 에 플러그인을 붙이면 그 profile 에서 `fos-ctx` 가 두 가지 일을 함께 한다([ADR-20261204 / connector-binding](../../../connectors/docs/adr/ADR-20261204-connector-binding.md)).
Control Plane MCP 호출에는 지금처럼 `_fos_ctx` 를 붙이고, 플러그인 MCP 도구 호출은 Control Plane 에 판정을 묻는다.
이름 대응 파일의 `isolated` 가 `false` 인 profile 이 바인딩 profile 이다. 칸의 뜻은 [`docs/features/connectors/connector-policy/flow.md`](../../../docs/features/connectors/connector-policy/flow.md) 의 "이름 대응" 이 갖는다.

| 도구 | 바인딩 profile 에서 하는 것 |
| --- | --- |
| 대응 파일의 서버와 맞는 도구 | Control Plane 에 묻는다. 등록 이름이 Control Plane MCP 의 접두사로 시작해도 묻고 `_fos_ctx` 를 붙이지 않는다 |
| 그 밖의 Control Plane MCP 도구 | 대응 파일이 없는 profile 과 같이 `_fos_ctx` 를 붙인다 |
| `execute_code`, 다른 MCP 서버의 도구, 내장 도구 | 건드리지 않는다. `skill_manage` 만 지금처럼 막는다 |
| `execute_code` 안에서 부른 플러그인 도구 | hook 에 `session_id` 가 오지 않아 묻지 않고 막는다 |

판정을 물을 때와 `_fos_ctx` 를 서명할 때 같은 profile 토큰을 쓴다. 그래서 바인딩 profile 에는 Control Plane MCP 의 토큰이 있어야 한다.
옛 설치 profile 과 다른 점은 대응에 없는 도구를 통과시키는 것이다. 그 profile 에는 Control Plane MCP 와 운영자가 넣은 MCP 서버가 함께 있어 막으면 그 서버들이 모두 막힌다.
그 대신 대응 파일에 그 profile 의 모든 플러그인 서버가 실려 있어야 한다. 바인딩 설치와 떼기가 manifest 를 읽지 못했거나 소유 기록의 서버 이름이나 실행 정의가 지금 manifest 와 다른 서버도 소유 기록의 이름으로 빈 `tools` 와 함께 싣는다.
뗀 서버도 빈 `tools` 로 남는다. 떼기 전에 시작한 실행이 그 서버를 쥐고 있기 때문이다.

플러그인 도구의 결과는 `transform_tool_result` hook 이 Control Plane 의 `ExternalData` 와 같은 `<external-data>` 로 감싼다.
hook 이 무엇을 묻고 막고 감싸는지 전체 표는 [`hermes/plugins/fos-ctx/README.md`](README.md) 의 "플러그인 도구 호출을 묻는다" 가, Hermes 가 그 hook 을 언제 부르는지는 [도구 hook 과 승인](../../docs/contract/tool-hooks.md#도구-결과를-바꾸는-hook) 의 "도구 결과를 바꾸는 hook" 이 갖는다.
