# 구글 드라이브 연결

상태: 일부 구현

covers: `docs/features/connectors/google-drive/spec.md`, `connectors/google-drive/`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/domain/RelayTools.java`

비서가 대화에서 내 구글 드라이브의 파일을 찾고, 내용을 읽고, 원본을 내려받는 기능이다. **지금은 찾기와 읽기만 된다.** 내려받기는 실제 구글 계정으로 결과의 모양을 본 뒤에 연다([PR 나눔](design.md#pr-나눔)). 찾기와 읽기도 실제 계정으로는 아직 확인하지 않아 운영 목록에 넣지 않았다. 흐름은 사용자가 2026-12-26 에 승인했다.

드라이브 도구를 직접 만들지 않고 구글이 운영하는 공식 MCP 서버에 붙인다. 첫 범위는 읽기뿐이다. 올리기, 공유, 휴지통 이동과 구글 포토는 넣지 않는다.

플러그인은 [`connectors/google-drive/`](../../../../connectors/google-drive/README.md) 에 있다. [구글 시트](../google-sheets/README.md)도 연결했으면 이름으로 말한 시트를 드라이브에서 찾아 연다.

| 문서 | 갖는 것 |
| --- | --- |
| [스펙](spec.md) | 요구와 인수 조건, 결정 |
| [흐름](flow.md) | 지금 흐름과 바꿀 흐름의 그림 |
| [기술 설계](design.md) | 붙이는 두 안의 비교, 바꿀 코드, PR 나눔, 실제 계정으로 확인할 것, Gmail 과 캘린더에 쓸 수 있는지 |

Google 단추 연결은 [플러그인 계정 연결 단추](../connector-oauth/README.md)가, 원격 MCP 서버에 붙는 방식은 [플러그인 연결](../connector/README.md)이 갖는다.
