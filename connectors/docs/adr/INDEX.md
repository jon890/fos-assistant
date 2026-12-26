# 플러그인 공통 ADR 목록

플러그인 형식, 연결과 붙이기, 도구 판정, 연결 비밀값처럼 여러 플러그인이 함께 따르는 결정이다.
플러그인 하나에만 속한 결정은 그 플러그인의 `docs/adr/` 에 있다. 둘 곳과 작성 규칙은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.
제품이 정한 규칙은 각 기능 README 의 「정한 규칙」 에 있다. 예를 들어 어느 에이전트에 저절로 붙이는지는 [연결한 서비스를 기본 비서가 직접 쓰기](../../../docs/features/connectors/primary-connections/README.md#정한-규칙) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-046](ADR-046-운영-비밀은-operator-env-와-다른-칸으로-선언하고-자식-mcp-프로세스에만-넣는다.md) | 운영 비밀은 다른 칸으로 선언하게 하고, 안전하게 넘길 길이 생길 때까지 받지 않는다 | Accepted |
| [ADR-049](ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md) | 플러그인 도구를 부를 수 있는지는 호출마다 Control Plane 이 판정한다 | Accepted |
| [ADR-20261007 / connector-owner-attachments](ADR-20261007-connector-owner-attachments.md) | 플러그인은 에이전트 주인의 첨부 폴더만 읽고, 그 경로는 설치가 정한다 | Accepted |
| [ADR-20261008 / connector-binding-guards](ADR-20261008-connector-binding-guards.md) | 플러그인은 에이전트 하나에만, 또는 실행 공간이 있는 곳에만 붙이라고 선언할 수 있다 | Accepted |
| [ADR-20261008 / connector-card](ADR-20261008-connector-card.md) | 플러그인 아이콘은 설치본 안의 파일만 받아 `<img>` 로 그린다 | Accepted |
| [ADR-20261008 / connector-output-files](ADR-20261008-connector-output-files.md) | 계산할 긴 목록은 파일로 넘기고 계산은 스크립트가 한다 | Accepted |
| [ADR-20261026 / plugin-standard-format](ADR-20261026-plugin-standard-format.md) | Claude Code 와 Codex 의 플러그인을 그대로 읽고, 우리만 쓰는 정보는 `assistant.json` 에 둔다 | Accepted |
| [ADR-20261026 / remote-mcp-plugin](ADR-20261026-remote-mcp-plugin.md) | 원격 MCP 플러그인은 운영자가 적은 주소에만 붙고, 사용자의 토큰은 헤더로만 보낸다 | Accepted |
| [ADR-20261101 / plugin-without-assistant-json](ADR-20261101-plugin-without-assistant-json.md) | `assistant.json` 이 없는 플러그인도 받되, 도구를 모두 쓰기로 본다 | Accepted |
| [ADR-20261120 / connector-oauth](ADR-20261120-connector-oauth.md) | 단추 연결의 로그인 주소는 우리가 아는 제공자 표에서만 가져온다 | Accepted |
| [ADR-20261130 / plugin-routines](ADR-20261130-plugin-routines.md) | 플러그인이 정기 작업과 브리핑 줄을 선언하면 Control Plane 이 서비스를 모른 채 돌린다 | Accepted |
| [ADR-20261201 / connector-upstream-rejection](ADR-20261201-connector-upstream-rejection.md) | 바깥 서비스가 거절한 까닭은 선언한 오류에서만 받아 바깥 글로 전한다 | Accepted |
| [ADR-20261201 / connectors-root](ADR-20261201-connectors-root.md) | 플러그인은 모두 저장소 루트 `connectors/` 에 두고, 실행 파일은 배포할 때 소스로 만든다 | Accepted |
| [ADR-20261201 / plugin-sandbox-mount](ADR-20261201-plugin-sandbox-mount.md) | 플러그인을 붙이면 그 설치본을 셸에 읽기 전용으로 보여 스킬이 실행기를 찾게 한다 | Accepted |
| [ADR-20261202 / connector-secrets](ADR-20261202-connector-secrets.md) | 연결 비밀값은 암호문으로 데이터베이스에만 두고, 허용한 도구 호출 하나에만 내준다 | Accepted |
| [ADR-20261204 / connector-apply](ADR-20261204-connector-apply.md) | 플러그인을 붙이거나 바꿔도 공유 gateway 를 재시작하지 않고, 어긋난 설치는 스스로 고친다 | Accepted |
| [ADR-20261204 / connector-binding](ADR-20261204-connector-binding.md) | 플러그인은 따로 도는 에이전트가 아니라 에이전트에 붙이는 도구다 | Accepted |
| [ADR-20261204 / connector-generic-connection](ADR-20261204-connector-generic-connection.md) | Control Plane 은 서비스를 모르고, 플러그인 선언만 읽어 연결한다 | Accepted |
| [ADR-20261213 / api-plugins-browser-playbooks](ADR-20261213-api-plugins-browser-playbooks.md) | 플러그인은 공식 API 만 잇고, 사이트 화면은 범용 브라우저와 작업 지식으로 다룬다 | Accepted |
| [ADR-20261225 / plugin-secret-arguments](ADR-20261225-plugin-secret-arguments.md) | 비밀 인자가 있는 도구는 기록에서 모든 인자 값을 가린다 | Accepted |
