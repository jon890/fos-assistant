# 브라우저 서비스 흐름

Control Plane 이 브라우저 컨테이너 안의 서비스에 서명한 요청을 보내고, 서비스가 요청을 확인한 뒤 HTTP 로 답하거나 원격 화면 연결을 여는 흐름이다.

대조: 2026-12-21 (8단계 옛 길 닫기)

기능 개요는 [README](README.md), 요구는 [스펙](spec.md), 구조와 단계는 [설계](design.md)에 있다.
Control Plane 이 부르는 동작은 켜기의 준비 확인(`ready`)과 켠 직후 탭 정리(`startup.trim`), 쓰기 전의 버전과 살아 있음 확인(`ready`), 그리고 지금 화면을 다루는 동작이다. 원격 화면은 서명한 연결 하나로 서비스와 주고받는다. 로그인 값 채우기와 제출 감지도 서비스가 맡는다. Chromium 에 직접 연결하는 길은 컨테이너 안에만 있다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  write[Control Plane 이 켜기 전에 프로필 폴더의 .fos-service/key 에 컨테이너 열쇠를 쓴다]:::cp
  read[시작 스크립트가 Chromium 을 띄우기 전에 열쇠 파일을 읽고 지운다]:::image
  spawn[시작 스크립트가 서비스를 띄우고 열쇠를 fd 3 의 파이프로 넘긴다]:::image
  call[Control Plane 이 요청에 시각, 한 번만 쓰는 값, 부른 쪽, 마감, 서명을 붙여 보낸다]:::cp
  check{서명과 시각, 한 번만 쓰는 값이 맞나}:::image
  reject[서명 없는 거절 no_key, bad_auth 또는 서명한 stale_request. 동작을 시작하지 않는다]:::image
  run[동작을 마감 안에서 돌린다]:::image
  log[기록 폴더에 정한 칸만 한 줄 남긴다]:::image
  answer[응답에 서명을 붙여 답한다]:::image
  verify[Control Plane 이 응답 서명을 확인한다. 다르면 닿지 못한 것으로 본다]:::cp
  write --> read --> spawn --> call --> check
  check -- 아니다 --> reject
  check -- 일반 요청 --> run --> log --> answer --> verify
  check -- 원격 화면 --> stream[서비스가 봉인한 열기를 확인하고 탭에 붙는다]:::image
  stream --> view[Control Plane 이 수락과 첫 탭을 확인한 뒤 웹에 화면을 보낸다]:::cp
  view --> input[사람과 탭 차지를 확인해 입력을 보내고 처리 확인을 받는다]:::cp
  input --> endStream[연결이 끊기면 앞 입력을 다시 보내지 않는다]:::cp
  classDef image fill:#e3f2fd,stroke:#1565c0
  classDef cp fill:#fff3e0,stroke:#ef6c00
```

## 계약

원본은 `browser-image/service/protocol.ts` 다. 응답과 서명의 견본은 `browser-image/tests/fixtures/service/` 에 있고 서비스 테스트와 Control Plane 테스트가 같은 파일을 읽는다.

- 서비스는 기준 포트 번호에 2를 더한 포트에서 연결을 받는다. Control Plane 의 고정 주소에서 온 연결만 받고, loopback 은 시작 스크립트의 살아 있음 확인(`GET /health`)만 받는다.
- 열쇠 파일은 32바이트의 base64 한 줄이다. 서명 열쇠는 `HMAC-SHA256(컨테이너 열쇠, "auth")` 다.
- 요청 머리는 `x-fos-time`(밀리초), `x-fos-nonce`, `x-fos-caller`, `x-fos-deadline`(받은 때부터의 밀리초), `x-fos-signature` 다. 서명 글은 설계의 "인증" 그대로이고 응답 서명은 `x-fos-signature` 머리로 온다.
- 동작은 `GET /v1/ready` 와 `POST /v1/startup.trim` 이다. `ready` 는 `service`, `operations`, `chromium` 과 Playwright 연결이 붙어 있는지(`attached`)를 답한다. 서비스는 뜨자마자 그 연결을 붙이기 시작하고 끊기면 다시 붙인다. `startup.trim` 은 빈 화면 하나만 남기고 복원된 탭을 닫은 수(`closed`)를 답한다.
- 지금 화면을 다루는 동작은 `screen.tabs`, `screen.read`, `screen.screenshot`, `document.read`, `screen.trim`, `screen.recover` 이다. 요청 본문과 응답, 닿지 못했을 때 다시 보내는지는 [설계의 "서비스 내부 계약"](design.md#서비스-내부-계약) 표가 갖는다. 2단계에 둔 `screen.ensure` 는 4단계의 이미지 PR 이 지웠고, 부르면 없는 동작(`unknown_operation`)으로 답한다.
- 8단계가 중계 대신 쓰는 동작은 `screen.windows`(모든 창과 연 창 관계), `screen.close`(번호와 주소 지문이 맞는 창 닫기), `screen.frame`(브라우저 카드의 작은 그림), `screen.blank`(지금 화면을 빈 화면으로 보내기)다. 카드 그림은 화면 사진과 같은 비밀 칸 판정을 거친다. 계약은 [설계의 "8단계 옛 길 닫기"](design.md#8단계-옛-길-닫기)가 갖는다.
- 화면을 바꾸는 동작은 `screen.navigate`(주소로 가기), `screen.act`(누르기와 묶음 조작), `screen.stop`(도는 조작 멈추기)이다. 서비스는 받은 대상이 지금 화면에 그대로일 때만 단계를 하고, 한 데까지를 `done` 과 `stopped` 로 답한다. 요청과 응답, 판정 순서는 [설계의 "3단계 바꾸는 동작"](design.md#3단계-바꾸는-동작) 이 갖는다. 대상 줄을 만드는 규칙의 견본은 `targets.json` 이다.
- `screen.entry` 는 간편인증 여는 항목 하나를 대신 누른다. 확인한 요소가 그대로일 때만, 승인 주소와 다른 사이트로 가는 이동과 새 창을 끊는 장치를 켠 채 누른다. Control Plane 의 간편인증 도구가 여는 항목 확인을 지난 뒤 부른다. 계약은 [서비스 연결 설계의 "PR8c 여는 항목 대신 누르기"](../../connectors/chat-service-connection/design.md#pr8c-여는-항목-대신-누르기)가 갖는다.
- 비서 도구 다섯의 정의와 결과 글의 원본은 `browser-image/service/agent-tools.ts` 다. 서비스는 실행 중에 이 파일을 읽지 않는다. 서비스 단위 테스트가 도구마다 쓰는 동작이 위 동작 목록에 있는지 본다. 모양은 [설계의 "4단계 도구 정의"](design.md#4단계-도구-정의) 가 갖는다.
  - Control Plane 은 원본에서 생성한 `mcp/browser-tools.json` 을 기동할 때 읽는다. `BrowserScreenTools` 의 안전 표가 도구의 공개 여부와 쓰기 판정을 정한다.
- 요청의 `pluginTabs`, `busyRootTabIds.relay`, `blockedSites` 와 `screen.trim` 의 `onlyOverflow` 는 와도 읽지 않는다. 그룹 차단 목록이 없어져 서비스는 내부 주소 거절과 플러그인이 맡는 사이트만 판정한다.
- 실패는 `{"ok": false, "code": ..., "kind": ...}` 이고 주소, 화면 글, 예외 메시지를 넣지 않는다.

| code | 상태 코드 | 응답 서명 |
| --- | --- | --- |
| `no_key` | 503 | 없음 |
| `bad_auth` | 401 | 없음 |
| `stale_request` | 401 | 있음 |
| `unknown_operation` | 404 | 있음 |
| `chromium_unreachable` | 502 | 있음 |
| `timeout` | 504 | 있음 |
| `internal` | 500 | 있음 |
| `blocked_site`, `owned_site` | 403 | 있음 |
| `tab_in_use`, `page_changed`, `tab_crashed`, `secret_visible` | 409 | 있음 |
| `too_large` | 413 | 있음 |
| `page_unreachable`, `navigation_retryable` | 502 | 있음 |
| `navigation_canceled` | 409 | 있음 |
| `site_refused`, `site_refused_screen` | 403 | 있음 |

## Control Plane 쪽

- 서버 비밀값 `browser_service` 하나에서 컨테이너마다의 열쇠를 계산한다(`ServiceKeys`). 열쇠는 보관하지 않는다. KEK 가 없는 설치는 그 값을 메모리에만 둔다. 이번 기동에서 값을 새로 만들었으면(KEK 가 없는 설치가 다시 떴거나, KEK 를 나중에 넣었거나, 저장된 줄을 잃었다) 뜰 때 열쇠를 넘긴 표시(`user_browser.service_container_id`)를 모두 비운다.
- 서명과 전송은 `BrowserServiceClient` 가 한다. 응답 서명이 다르거나 서명 없는 거절(`no_key`, `bad_auth`)이면 닿지 못한 것으로 본다. 닿지 못했을 때 다시 보내도 되는 동작은 `service-restart-wait` 까지 기다려 서명을 새로 만들어 한 번 다시 보낸다.
- 지금 화면을 다루는 동작의 요청을 만들고 응답의 모양을 확인하는 것은 `BrowserServiceScreens` 다. 서명이 맞아도 약속한 칸이 없거나 모양이 다르면 닿지 못한 것으로 본다. `browser` 의 도구 쪽(`BrowserTabControl`, `BrowserHtmlRead`, `BrowserCurrentScreen`)은 포트 `BrowserScreenLink` 로만 부른다.
- 읽기와 사진은 사람 차지와 로그인 잠금, 지킬 창 조회를 먼저 지나야 서비스에 요청 한 번을 보낸다. 답을 받은 뒤 사람 차지와 지킬 창, 돌아온 주소를 다시 보고, 달라졌으면 내용을 버린다. 실패 code 를 도구 상태로 옮기는 표는 [설계의 "사이트 판정 순서와 응답"](design.md#사이트-판정-순서와-응답)이 갖는다.
- 사람의 원격 화면은 `screen.stream` 이 있어야 열고, 자동 조작은 이 동작을 요구하지 않는다. 새로 켜면 두 용도에 필요한 동작을 모두 확인한다. 옛 브라우저에서 로그인 칸을 채우는 중이면 교체를 미루고 화면 열기는 실패한다.
- `UserBrowserService` 가 요청자와 컨테이너를 확인하면 `BrowserScreens` 가 `GET /v1/screen.stream` 으로 연결한다. 양방향 메시지를 방향마다 다른 열쇠로 봉인한다. 수락과 첫 탭을 받은 뒤 웹에 화면을 보내고, 탭을 옮기면 앞 탭의 그림과 확인 창을 버린다.
- 사람 입력과 시작 주소는 주인이 사람이고 탭을 비서가 쥐지 않았을 때만 보낸다. 크기만 주인 판정에서 뺀다. 탭을 비서가 쥐었을 때 바꾼 크기는 놓은 뒤 마지막 값만 적용한다. 차지를 넘길 때 이미 보낸 입력의 확인을 최대 1초 기다리고, 확인하지 못하면 조작을 시작하지 않는다. 카드가 끝날 때도 마지막 입력의 확인을 같은 시간만 기다리고, 오지 않아도 화면을 닫는다. 서비스가 끊기면 종료 사건 없이 웹 연결을 끝내 새 화면을 열게 한다. 앞 입력은 다시 보내지 않는다. [원격 화면 계약](design.md#5단계-원격-화면)이 메시지와 되돌리는 순서를 정한다.
- Control Plane 이 쓰려는 동작 목록은 `ServiceOperation` 이고 `test/repo/browser-service-operations.test.ts` 가 이미지의 목록과 대조한다. 서명 글은 이미지의 견본 파일로 대조한다.
- 켜진 브라우저를 쓰려는 자리가 지나는 진입점과 껐다 켜기, 서비스가 거듭 죽어 끝난 컨테이너의 처리, 기록 파일 정리는 [사용자 브라우저 흐름](../user-browser/flow.md) 의 "버전 맞추기", "서비스가 거듭 죽어 끝난 컨테이너", "점검과 재시작" 이 갖는다.

## 서비스 프로세스

- 서비스는 시작 스크립트의 네 번째 자식이다. 서비스가 끝나면 다른 자식을 끄지 않고 10분 안에 죽은 수가 하나면 0.5초, 둘이면 1초 뒤에 다시 띄운다. 같은 열쇠를 다시 넘긴다.
- 시작 스크립트가 2초마다 살아 있음을 확인하고 연달아 3번 답이 없으면 강제로 끝내 다시 띄운다.
- 10분 안에 3번 죽으면 Chromium 을 먼저 끄고 종료 코드 76 으로 컨테이너를 끝낸다.
- 기록은 프로필 폴더 안의 `.fos-service/log/actions-<UTC 날짜>-<순번>.jsonl` 이다. 칸은 `at`, `op`, `caller`, `site`, `ms`, `result`, `code`, `steps`, `kind` 뿐이다. 파일 하나 2MiB, 프로필 하나 16MiB, 7일이 상한이다. 거절한 요청과 살아 있음 확인은 남기지 않고, 거절의 종류와 수만 10초에 한 줄로 컨테이너 로그에 남긴다.
