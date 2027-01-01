# backend

## 패키지 배치

- 기능은 `<기능>[.<하위 기능>].<역할>`로 나누고 관리자 전용 기능만 `admin`에 둔다. 새 빈은 `application.service`나 `application.support`에 둔다.
- 구조 규칙을 바꾸기 전에 [패키지 경계](docs/code-architecture.md)를 확인한다. 기존 위반을 옮기면 기준 파일도 같은 커밋에서 줄인다.
- 마이그레이션은 [스키마 규칙](docs/data-schema.md)을 따른다. 실제 MySQL 검사에는 Docker가 필요하다.

### `mcp` 의 패키지

- 서버와 인증은 `mcp.server`, 등록은 `mcp.registry`, 개별 도구는 `mcp.tool.<주제>`에 둔다. 다른 기능은 MCP의 port와 DTO만 사용한다.
- [도구 등록 규칙](docs/adr/ADR-20261225-mcp-tool-registry.md)에 따라 `McpToolName`, `McpTool` 구현체, 인자 record와 [DB 지시문](core/src/main/resources/db/instructions/README.md)을 추가한다. 카탈로그나 컨트롤러에 개별 도구를 등록하지 않는다.
- 설정별 입력은 `variant()`와 `call`에서 함께 제한한다. 기존 선언을 옮기면 `McpToolMoveTest`로 목록을 대조한다.

## 코드 규칙

- `backend/`에서 `./gradlew qualityCheck`로 검사한다. 자동 수정은 `git fetch origin` 후 `./gradlew rewriteChanged`, `./gradlew spotlessApply` 순서다. 중단 시 `rewriteChanged:` 로그의 백업으로 범위 밖 변경을 확인한다.
- 기본 범위는 origin/main과의 공통 조상 이후 변경 파일이다. 전체 포맷에는 `-PformatAll=true`를 쓰고 [포맷 변경을 분리한다](../docs/code-rules/rule-43.md).
