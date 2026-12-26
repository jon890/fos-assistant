# 개발 현황

상태: 구현됨

관리자가 assistant 웹에서 이 저장소의 개발 문서와 로드맵을 보며 큰 그림을 점검하는 기능이다.

covers: `web/src/lib/dev-docs/catalog.ts`, `web/src/lib/dev-docs/links.ts`, `web/src/lib/dev-docs/access.ts`, `web/Dockerfile`

이미지에 문서를 넣는 방식과 화면의 목록, 본문, 링크 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 스펙 [`dev-overview/spec.md`](spec.md), 구조는 설계 [`dev-overview/design.md`](design.md)가 갖는다.
진행 보드는 웹에 연결하지 않는다(스펙 DECISION18).
로드맵(`docs/prd.md` 의 "로드맵" 절)은 코디네이터가 큰 작업이 끝나거나 새로 생길 때 PR 로 갱신한다.

처음 볼 곳은 이렇다.

- 관리자 확인: `web/src/lib/dev-docs/access.ts`
- 문서 목록: `web/src/lib/dev-docs/catalog.ts`
- 문서 안 링크 바꾸기: `web/src/lib/dev-docs/links.ts`
- 이미지에 문서 넣기: `web/Dockerfile`
- 테스트: `web/test/unit/dev-docs-*.test.ts`, `web/test/node/dev-docs-access.test.ts`, `web/test/browser/dev-docs.spec.ts`
