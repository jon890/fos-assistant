# connectors

플러그인이다. 서비스마다의 도구와 스킬, 그 사이트를 다루는 법, 안전 경계 선언(`assistant.json`)을 갖는다.
Control Plane 과 Hermes plugin 은 서비스 이름을 모르고, 서비스별 동작은 여기에만 둔다. 나누는 기준은 [`docs/code-architecture.md`](../docs/code-architecture.md) 의 「Control Plane 과 플러그인이 맡는 것」 이 갖는다.

| 자리 | 무엇 |
| --- | --- |
| `<id>/` | 플러그인 하나. 디렉터리 이름이 `assistant.json` 의 `id` 다. 커리어만 앞에 `fos-` 를 붙인 `fos-career` 다 |
| `changes/<id>/` | 머지 뒤 버전에 반영할 바뀐 점 조각. 플러그인으로 세지 않고 묶지 않는다. 꼴은 `README.md` 의 「버전과 바뀐 점」 이 갖는다 |
| `career/runner/` | 커리어의 노트북 실행기 소스와 설정. 묶음에는 이것으로 만든 실행 파일만 들어간다 |
| `core/` | 플러그인이 함께 쓰는 코드. 실행 파일에 묶이면 `runtime/` 과 `connector/`, 빌드와 묶음 검사에만 쓰면 `bundle/` 에 둔다. 플러그인으로 세지 않는다 |
| `core/runtime/retry.ts` | GitHub, Gmail, 구글 캘린더, 커리어가 GET의 일시 실패를 한 번 더 시도할 때 쓰는 공통 모듈 |
| `core/runtime/mail-text.ts` | Gmail 과 네이버 메일이 메일의 머리와 HTML 본문을 글로 바꿀 때 쓰는 공통 모듈 |
| `core/runtime/mcp-runtime.ts`, `core/runtime/mcp-errors.ts` | 바로 아래 플러그인의 MCP 서버가 함께 쓰는 시작 코드와 도구 결과, 오류, 진단 줄 |
| `core/connector/` | 새 플러그인이 채울 계약(`defineConnector`)과 HTTP 요청, 오류의 공통 구현. `example/` 이 가장 작은 본보기다. 까닭은 [기본 플러그인](../docs/features/connectors/connector-base/README.md) 이 갖는다 |
| `core/bundle/package.ts`, `Dockerfile` | 플러그인을 모아 Hermes 에 설치할 배포 묶음을 만든다 |
| `core/bundle/plugin-build.ts`, `core/bundle/plugin-check-bundle.ts`, `core/bundle/agent-skills.ts` | 바로 아래 플러그인이 함께 쓰는 빌드와 묶음 검사, 비서용 스킬 검사. 플러그인마다 복사하지 않는다 |

| 문서 | 언제 보는지 |
| --- | --- |
| [`connectors/README.md`](README.md) | 플러그인을 만들 때, `assistant.json` 의 형식과 배포 묶음 계약 |
| [`docs/features/connectors/connector/flow.md`](../docs/features/connectors/connector/flow.md) | 연결과 붙이기 흐름, 커리어 플러그인의 배치 |
| [`docs/features/connectors/`](../docs/features/connectors/README.md) 아래 | 플러그인 하나의 개발 내용 |
| `<id>/docs/adr/INDEX.md`, [`career/docs/adr/INDEX.md`](career/docs/adr/INDEX.md) | 플러그인 하나에만 속한 결정. 둘 곳은 [`docs/adr/INDEX.md`](../docs/adr/INDEX.md) 의 「둘 곳」 이 갖는다 |
| [ADR-20261201 / connectors-root](docs/adr/ADR-20261201-connectors-root.md) | 플러그인을 이 자리에 모은 까닭과 묶음 안 자리를 바꾸지 않는 까닭 |

## 플러그인을 더하기 전에

**서비스가 공식으로 여는 MCP 서버가 있으면 그것을 쓴다. 같은 일을 하는 도구를 직접 만들지 않는다**(사용자 결정 2026-12-28).

1. 그 서비스의 공식 문서에서 MCP 서버의 주소, 인증 방법, 도구, 사용 조건을 확인한다. 제삼자가 만든 서버는 공식으로 보지 않는다.
2. 있으면 원격 MCP 플러그인으로 붙인다([ADR-20261026 / remote-mcp-plugin](docs/adr/ADR-20261026-remote-mcp-plugin.md)). 연결 단추의 규칙은 [ADR-20261120 / connector-oauth](docs/adr/ADR-20261120-connector-oauth.md) 이 갖는다.
3. 도구를 직접 만드는 것은 공식 서버에 없는 일이거나, 고칠 수 있는 범위를 더 좁혀야 할 때뿐이다. 프로필 README 만 고치는 도구가 그 예다. 까닭을 그 플러그인의 문서에 한 줄로 적는다.
4. 공식 서버의 도구도 [도구 정책](README.md#도구-정책)을 따른다. 돈이 나가는 일만 승인받고, 보내기는 카드 없이 실행해 작업 기록에 남긴다. 공식 서버는 `default_tool_policy` 를 `deny` 로 두고, 되돌리기 어려운 삭제 도구는 선언하지 않는다. `ask` 로 두면 선언하지 않은 도구도 사람이 연 대화에서 카드 없이 실행된다.

이미 만든 도구가 공식 서버와 겹치면 새 기능을 더하지 않고, 바꿀 수 있는지부터 본다.

## 변경 전에 고를 규칙

| 변경 대상 | 규칙 |
| --- | --- |
| 서비스별 동작을 둘 곳 | [rule-65](../docs/code-rules/rule-65.md) |
| 운영 값과 공개 정보 | [rule-46](../docs/code-rules/rule-46.md) |

플러그인 검사는 저장소 root 에서 `node scripts/checks/plugins/check-connectors.ts` 로 돌린다. 묶음과 공통 검사는 `README.md` 의 「배포 묶음」 과 「공통 검사」 가 갖는다.

TypeScript 포맷은 [`web/AGENTS.md`](../web/AGENTS.md) 를 따른다. 설치 파일을 포맷했으면 README 의 「버전과 바뀐 점」에 따라 패치 조각을 더한다.
