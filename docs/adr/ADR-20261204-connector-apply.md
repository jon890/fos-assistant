## ADR-20261204 / connector-apply: 플러그인 설치는 공유 gateway 를 재시작하지 않고 MCP 설정 맞추기와 그 서버만 껐다 켜기로 반영하며, Control Plane 이 스스로 확인한다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- **areas**: `operations`
- 이전 기록: [ADR-20261007 / connector-live-reload](archive/ADR-20261007-connector-live-reload.md) 와 그것을 일부 대체한 [ADR-20261120 / connector-auto-apply](archive/ADR-20261120-connector-auto-apply.md). 두 결정을 하나로 합쳤다. [ADR-083](archive/ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md) 의 "붙이면 재시작 뒤 관리자 반영 완료로 `READY`" 는 이 결정이 대체한다.
- **현재 규칙의 원본**: [연결 반영 자동화 설계](../features/connectors/connector/design.md), [플러그인 연결](../features/connectors/connector/flow.md) 의 "바인딩의 반영 맞추기", [`dashboard-profile-api/README.md`](../../hermes/plugins/dashboard-profile-api/README.md) 의 플러그인 절
- 바인딩 자체의 계약은 [ADR-20261204 / connector-binding](ADR-20261204-connector-binding.md), `READY` 바인딩의 정의 어긋남 점검은 [ADR-20261009 / connector-install-drift](ADR-20261009-connector-install-drift.md) 가 갖는다.

### 결정

**바인딩 설치는 공유 gateway 를 재시작하지 않는다. 설치가 무엇을 바꿨는지에 따라 gateway 의 주기적 MCP 설정 맞추기, 그 서버만 껐다 켜기, 재기동 감지 가운데 하나로 반영하고, Control Plane 이 스스로 확인해 `READY` 로 둔다.**

| 설치가 바꾼 것 | 반영 방법 | 대시보드 답 |
| --- | --- | --- |
| 새 MCP 서버 이름, 뗀 이름을 다시 붙임(2026-12-26 에 더함) | gateway 의 다음 맞추기 주기가 연결한다. 옛 연결이 아직 남았으면 정의가 다른 것을 보고 새로 연결한다. 정의가 늘 달라지도록 로컬 플러그인은 붙일 때마다 새 표시를 넣고, 중계하는 원격은 주소에 바인딩 번호가 있다 | `reload_pending: true` |
| 스킬 파일 | 같은 쓰기에서 `skills.disabled` 의 색인 표식을 새 값으로 바꾼다 | `reload_pending: true` |
| 이름 대응 파일만 | `fos-ctx` 가 호출마다 읽으므로 따로 할 것이 없다 | `reload_pending: true` |
| 이미 있던 서버의 정의나 그 서버의 `.env` 줄. 중계하지 않는 원격 플러그인은 뗀 이름을 다시 붙인 것도 같다 | Control Plane 이 도는 답이 끝난 뒤 그 서버만 껐다 켠다(아래) | `restart_required: true`, `cycle_available: true` |
| `fos-ctx` plugin 파일 | 재시작을 기다린다. Control Plane 이 gateway 재기동을 알아채 반영 맞추기를 한다(아래) | `plugin_updated: true` |
| 떼기 | gateway 의 다음 주기가 그 서버만 끊는다. 스킬은 색인 표식을 바꿔 다음 실행에서 뺀다 | `reload_pending: true`. Control Plane 의 떼기는 바인딩 행을 지우므로 이 칸을 쓰지 않는다 |

- **반영 예정 확인**: 재시작 없이 반영될 설치를 보낸 뒤 Control Plane 은 맞추기 두 주기가 지난 시각(`assistant.connector.binding.apply-delay`)에 그 바인딩의 반영 맞추기를 스스로 돌려 `READY` 로 둔다. 이 시각은 상한이다. Control Plane 이 중계하는 원격 플러그인은 gateway 가 설치 뒤에 중계로 새로 붙어 도구 목록까지 받으면 기다리지 않고 바로 돌린다(2026-12-24 에 더함).
- **그 서버만 껐다 켜기**: Control Plane 이 그 profile 의 실행이 비기를 최대 10분 기다린 뒤 대시보드 plugin 에 설정의 그 서버 항목만 `enabled: false` 로 쓰게 하고(소유 기록은 그대로 둔다), 두 맞추기 주기 뒤 다시 켜게 한다. 다시 켠 설치는 반영 예정 확인이 맡는다.
- **재기동 감지**: 대시보드 plugin 이 Hermes 의 `gateway.status` 로 gateway 프로세스의 시작 시각을 답하고, Control Plane 이 그 시각보다 앞서 재시작 대기가 된 바인딩을 스스로 반영 맞추기 한다.
- **공유 gateway 재시작**: 운영 정기 작업이 한다. Control Plane 은 재시작 대기 수와 진행 중 실행 수를 서비스 토큰 조회로 답할 뿐 재시작하지 않는다.
- **관리자 반영 완료**: 자동 반영이 실패했거나 오래 남은 대기에 쓰는 비상 수단이다. 자동 경로가 한 번 실패하면 다시 시도하지 않고 그룹 관리자에게 알린다.

### 맥락

[ADR-083](archive/ADR-083-커넥터는-사용자가-한-번-연결하고-자기-에이전트에-여럿-붙여-그-에이전트가-도구를-직접-부른다.md) 의 바인딩은 붙이면 재시작 대기가 되고, 관리자가 공유 gateway 를 재시작한 뒤 반영 완료를 눌러야 `READY` 가 됐다. 재시작은 모든 사용자의 대화를 잠깐 끊는다.

운영과 같은 Hermes 이미지의 일회성 컨테이너에서 아래를 확인했다(2026-10-07).

- 공유 gateway 의 housekeeping 이 60초마다 profile 마다 `mcp_servers` 의 이름과 살아 있는 연결을 맞춘다(`gateway/run_profile_reconcile.py` 의 `_mcp_config_reconciler`). 새 이름은 연결하고 빠졌거나 `enabled: false` 인 이름은 그 profile 의 그 서버만 끊는다. 서버를 더하고 40초에서 60초 안에 그 profile 의 다음 실행이 새 도구를 불렀다. 같은 profile 의 다른 서버와 다른 profile 의 서버는 PID 가 그대로였다
- API server 는 요청마다 agent 를 새로 만들고 설정을 다시 읽는다. 새로 연결된 MCP 도구는 다음 실행부터 보인다
- 맞추기는 이름만 비교한다. `.env` 의 토큰만 바꾸면 옛 프로세스가 옛 값으로 남았다. `enabled: false` 로 한 주기 끄고 되돌리면 재시작 없이 반영됐고 그 플러그인만 2분에서 3분 멈췄다. Hermes v1.0.8 부터는 정의도 비교한다. 2026-12-26 에 v1.0.8 이미지의 맞추기 함수를 직접 돌려, 한 주기 안에 떼고 인자나 env 를 바꿔 다시 붙인 서버는 새 프로세스로 바뀌고 같은 정의면 옛 프로세스가 그대로 답하는 것을 확인했다. 재연결에 실패해 쉬는 서버는 같은 정의로 다시 붙이면 도구가 없는 채로 남고, 표시만 다른 정의로 붙이면 새로 연결됐다
- gateway 의 스킬 색인 캐시 키에는 디렉터리 내용이 없다. `skills.disabled` 에 없는 이름을 하나 넣자 그 profile 의 다음 실행 색인에 새 스킬이 모두 나타났다
- 대시보드와 공유 gateway 는 같은 컨테이너의 다른 프로세스다. 둘 사이의 통로는 파일과 제어 소켓뿐이고 제어 소켓에는 MCP 를 다시 읽는 동사가 없다

처음(2026-10-07)에는 값 교체가 드물어 껐다 켜기를 채택하지 않고 재시작 대기로 두었다.
실행기 정의의 리비전 때문에 값 교체와 manifest 변경 뒤 재설치가 모두 정의 변경이 되어 흔해졌다.
운영은 배포 때 이미 gateway 를 재시작하지만 Control Plane 은 그것을 알 길이 없었고, 배포 뒤 정의 어긋남 점검이 다시 설치하면 재시작 뒤에 새 대기가 생겼다.
2026-11-20 에 사용자가 사람이 확인하지 않아도 끝나기를 원했다(스펙 [`spec.md`](../features/connectors/connector/spec.md), 확인 2026-11-20).

### 대안 기각

- **대화의 `/reload-mcp`**: profile 범위로 다시 연결하지만 API server 경로에서는 명령으로 처리되지 않는다.
- **제어 소켓의 `reload-plugins`**: `fos-ctx` 갱신을 그 profile 에만 반영하지만, 다시 읽는 동안 hook 목록이 비어 그 profile 의 플러그인 호출이 판정 없이 나갈 수 있다.
- **`unserve-profile` 뒤 `serve-profile`**: adapter 만 다시 만들고 MCP 연결은 그대로 쓴다. 값 교체에 효과가 없다.
- **`fos-ctx` 가 gateway 프로세스 안에서 내부 MCP 함수를 부른다**: 즉시 다시 연결하지만 Hermes 내부 함수에 기대고 plugin 적재에 부작용을 둔다.
- **재시작 감지만 쓰고 껐다 켜기를 쓰지 않는다**: 배포 재시작 뒤의 재설치가 다시 대기를 만들어 재시작이 한 번 더 필요하다.
- **plugin 이 끄고 켜기를 타이머로 혼자 한다**: 대시보드가 그 사이 다시 뜨면 서버가 꺼진 채 남고, 실행이 비기를 기다리는 판단에 필요한 실행 기록이 Control Plane 에 있다.
- **`fos-ctx` 가 적재될 때 표식을 남겨 재시작을 알린다**: plugin 을 다시 읽을 때도 표식이 바뀌어 재시작으로 잘못 본다.
- **Control Plane 이 마지막으로 본 gateway 식별자를 메모리에 두고 바뀌면 재시작으로 본다**: 배포는 Control Plane 도 함께 다시 띄우므로 배포 때의 재시작을 놓친다.
- **Control Plane 이나 plugin 이 gateway 를 재시작한다**: 사용자 요청에서 재시작하지 않는다는 원칙과 운영이 재시작 수단을 소유한다는 경계를 어긴다.

### 결과

- 얻는 것:
  - 플러그인을 붙이거나 값을 바꿔도 다른 사용자의 대화가 끊기지 않는다. 배포 뒤 재설치도 몇 분 안에 사람 없이 끝난다.
  - 남은 재시작은 운영 정기 작업이 대화가 없는 틈에 한다.
- 감당할 것:
  - 중계하지 않는 플러그인(로컬 등)의 반영 판정은 gateway 를 직접 보지 못한다. 두 주기를 기다린 뒤 설치 상태와 probe 로 판정한다. probe 가 성공해도 gateway 쪽 연결만 실패한 경우는 첫 실제 호출의 오류로 드러난다.
  - 끈 뒤 두 주기는 중계하는 플러그인도 줄이지 않는다. gateway 가 옛 연결을 끊었는지 확인할 신호가 없고, 끊기 전에 켜면 옛 연결이 남는다.
  - 껐다 켜는 동안 그 플러그인 도구는 2분에서 3분 멈춘다. 실행이 10분 넘게 이어지면 진행 중인 그 서버의 호출이 끊길 수 있다.
  - 맞추기, `enabled: false` 처리, 스킬 색인 캐시 키, `gateway.status` 는 Hermes 의 공식 계약이 아니라 소스와 실측으로 확인한 것이다. `hermes/tests/hermes_contract.py` 와 Hermes 계약 테스트가 올릴 때 확인한다.
  - 꺼진 서버가 남은 채 plugin 을 되돌리면 그 바인딩 하나가 "운영자가 바꾼 서버" 로 거절된다. 운영은 되돌리기 전에 끄기 기록이 빈지 확인한다.
  - 자동 경로가 한 번 실패하면 다시 시도하지 않고 관리자에게 넘긴다. 일시 장애도 관리자의 다시 확인이 필요하다.
  - 이어지는 대화는 저장한 시스템 프롬프트를 다시 쓸 수 있어 새 스킬 색인이 새 대화부터 보일 수 있다.

- **확인 방법**: 설계의 "검증 전략" 과 배포 뒤 실제 값 교체 왕복(`fos-home-infra` 절차)
- **적용 범위**: 바인딩 설치(`mode: bind`), Control Plane 의 반영 예정 확인, 껐다 켜기, 재기동 감지, 재시작 조회, 관리자 알림과 반영 완료, 대시보드 plugin 의 바인딩 설치 답과 `GET /api/gateway`.
