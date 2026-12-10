# GitHub 플러그인

상태: 설계까지

covers: `docs/features/connectors/github/spec.md`

비서가 브라우저 화면을 조작하지 않고 GitHub API 로 이슈를 검색, 조회, 등록하고 댓글과 라벨을 다루며, 다음 단계에서 PR 의 바뀐 파일을 읽고 리뷰 댓글을 다는 범용 플러그인이다. 구현 전이다.

- 요구와 결정: [스펙](spec.md)
- 플러그인 자리, 도구와 인자, 중복 판정, 오류 안내, PR 나눔: [설계](design.md)
- 계정 연결은 [플러그인 계정 연결 단추](../connector-oauth/README.md) 의 GitHub App 연결을 그대로 쓴다.
- 플러그인 공통 계약은 [플러그인 만들기](../../../../connectors/README.md), [플러그인 연결](../connector/flow.md), [플러그인 도구 정책](../connector-policy/flow.md) 이 갖는다.
