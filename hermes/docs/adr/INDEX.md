# hermes ADR 목록

Hermes 에 설치하는 plugin 과 profile 틀(`hermes/`)의 코드가 지키는 결정이다.
여러 플러그인에 걸친 결정은 [`connectors/docs/adr/`](../../../connectors/docs/adr/INDEX.md) 에 둔다. 아직 옮기지 않은 것은 아래 목록에 있다.
무엇을 ADR 로 두는지와 문서의 모양, 둘 곳은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

<!-- adr-list begin: scripts/docs/adr-index.ts 가 만든다. 고치지 말고 ADR 을 고친 뒤 그 스크립트를 돌린다. -->

## 결정 목록

결론이 `-` 인 문서는 아직 [새 모양](../../../docs/adr/INDEX.md#문서-하나의-모양)으로 다시 쓰지 않았다. 다른 ADR 이 고친 부분은 `scripts/docs/adr-old-form.json` 의 설명을 본다.

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-088](ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-테스트로-확인한다.md) | 대시보드 plugin 은 감싸는 경로의 바꿔 끼우기를 두고, 기대는 Hermes 내부 지점을 계약 테스트로 확인한다 | - | Accepted |
| [ADR-20261008 / connector-output-files](ADR-20261008-connector-output-files.md) | 커넥터는 계산할 목록을 그 에이전트 실행 공간에 읽기 전용으로 붙는 파일로 내고, 계산은 스크립트가 한다 | - | Accepted |
| [ADR-20261008 / execute-code-unattended](ADR-20261008-execute-code-unattended.md) | docker 실행 공간을 쓰는 profile 은 API 경로의 `execute_code` 를 승인 없이 컨테이너에서 돌린다 | - | Accepted |
| [ADR-20261011 / connector-source-build](ADR-20261011-connector-source-build.md) | 커넥터 실행 파일은 소스로 빌드하고 Git 으로 추적하지 않는다 | - | Accepted |
| [ADR-20261026 / plugin-standard-format](ADR-20261026-plugin-standard-format.md) | 플러그인은 Claude Code, Codex 플러그인 형식을 그대로 읽고, assistant 전용 정보는 `assistant.json` 하나에 덧붙인다 | - | Accepted |
| [ADR-20261026 / remote-mcp-plugin](ADR-20261026-remote-mcp-plugin.md) | 원격 MCP 플러그인은 운영자가 믿은 주소에만 붙고, 사용자의 토큰은 헤더로만 간다 | - | Accepted |
| [ADR-20261101 / plugin-without-assistant-json](ADR-20261101-plugin-without-assistant-json.md) | `assistant.json` 이 없는 표준 플러그인도 받고, 그 도구는 모두 호출마다 사람이 승인한다 | - | Accepted |
| [ADR-20261118 / web-search-backend](ADR-20261118-web-search-backend.md) | 웹 검색 서비스는 값을 정하지 않고 Hermes 자동 선택을 유지하며 OpenAI 내장 검색은 쓰지 않는다 | - | Accepted |
| [ADR-20261120 / plugin-agent-skills](ADR-20261120-plugin-agent-skills.md) | 플러그인의 에이전트용 스킬은 붙이기로 설치하고, 실행기가 필요한 스킬은 운영이 셸 env 를 준 profile 에만 둔다 | - | Accepted |
| [ADR-20261121 / sandbox-default-policy](ADR-20261121-sandbox-default-policy.md) | 실행 공간 정책에 목록 밖 named profile 을 위한 기본 설정을 둔다 | - | Accepted |
| [ADR-20261201 / plugin-sandbox-mount](ADR-20261201-plugin-sandbox-mount.md) | 대시보드 plugin 이 붙인 플러그인의 설치본을 실행 공간에 읽기 전용으로 붙이고 그 자리를 `CLAUDE_PLUGIN_ROOT` 로 준다 | - | Accepted |
| [ADR-20261203 / general-purpose-plugins](ADR-20261203-general-purpose-plugins.md) | 공개 서비스의 범용 플러그인은 이 저장소에서 유지보수한다 | - | Accepted |

## 보관

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-064](archive/ADR-064-범용-커넥터는-이-저장소의-hermes-connectors-에-두고-저장소가-유지보수한다.md) | 범용 커넥터는 이 저장소의 `hermes/connectors/` 에 두고 저장소가 유지보수한다 | - | Superseded |
| [ADR-20261012 / bodyless-request-diagnostics](archive/ADR-20261012-bodyless-request-diagnostics.md) | 관리 bootstrap이 요청 진단 writer를 본문 없는 writer로 교체한다 | - | Retired |
| [ADR-20261025 / connector-operator-base-url](archive/ADR-20261025-connector-operator-base-url.md) | 공개 오픈소스 서비스의 커넥터는 운영자가 띄운 그 서비스의 기준 주소 하나만 운영 값으로 받는다 | - | Superseded |
| [ADR-20261103 / connector-vault-key](archive/ADR-20261103-connector-vault-key.md) | 커넥터 보관 파일은 Control Plane KEK 와 다른 key 로 대시보드 plugin 이 암호화한다 | - | Superseded |
| [ADR-20261110 / korail-ktx-connector](archive/ADR-20261110-korail-ktx-connector.md) | 코레일 KTX 는 내 브라우저의 코레일 화면을 고정 단계로 눌러 한 번 조회하고, 약관 위험은 사용자가 감수한다 | - | Retired |

<!-- adr-list end -->
