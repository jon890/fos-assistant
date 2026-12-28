# GitHub 플러그인

상태: 구현됨

covers: `connectors/github/`

- 코드: [GitHub 플러그인](../../../../connectors/github/README.md)
- 범위: [스펙](spec.md), [설계](design.md), [흐름](flow.md)

GitHub 공식 원격 MCP 서버로 이슈, PR, 파일, 코드, 커밋과 Actions 로그를 읽는다. 사용자가 부탁한 이슈, 라벨, 댓글, PR 댓글 리뷰와 프로필 README 및 `agent-usage.svg` 사용량 차트를 쓴다.

플러그인의 [도구 선언](../../../../connectors/github/assistant.json)이 노출 범위를 정한다. [GitHub 스킬](../../../../connectors/github/skills/github/SKILL.md)이 쓰기 전 조회와 결과 확인을 맡는다. 변경 근거는 [공식 서버 전환 이슈](https://github.com/jon890/fos-assistant/issues/3577)에 있다.
