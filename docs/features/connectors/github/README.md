# GitHub 플러그인

상태: 구현됨

covers: `connectors/github/`

비서가 브라우저 화면을 조작하지 않고 GitHub API 로 이슈를 검색, 조회, 등록하고 댓글과 라벨을 다루며, PR 을 읽고 댓글 종류의 리뷰를 다는 범용 플러그인의 개발 문서다.
이슈 도구와 같은 App 을 쓰는 연결의 해제(PR1), 그 해제의 안내 문구(PR1 화면), 코드 리뷰 도구(PR2)를 모두 구현했다.
연결부터 이슈 등록까지의 흐름과 도구 정책, 권한, 보안 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 아래와 같다.

- 코드: [`connectors/github/`](../../../../connectors/github). 선언은 `connectors/github/assistant.json`, 전용 테스트는 [`tests/`](../../../../connectors/github/tests)
- 사용자 안내: [GitHub 플러그인 README](../../../../connectors/github/README.md)
- 요구와 결정: [스펙](spec.md). 도구의 인자와 결과, 같은 제목 찾기, 오류 코드, PR 나눔: [설계](design.md)
- 계정 연결은 [플러그인 계정 연결 단추](../connector-oauth/README.md) 의 GitHub App 연결을 그대로 쓴다. 같은 App 을 쓰는 연결의 해제는 그 [설계](../connector-oauth/design.md)의 "취소 범위" 가 갖는다
- 플러그인 공통 계약은 [플러그인 만들기](../../../../connectors/README.md), [플러그인 연결](../connector/flow.md), [플러그인 도구 정책](../connector-policy/flow.md) 이 갖는다

## 서버와 검사

TypeScript 서버를 의존성까지 `dist/github-mcp.js` 하나로 묶는다. 생성 entry는 Git에서 추적하지 않고 실행 파일은 Bun 이다.
빌드와 묶음 검사는 다른 플러그인과 같이 공용 `connectors/plugin-build.ts` 와 `connectors/plugin-check-bundle.ts` 를 쓴다.
전용 테스트는 [`tests/`](../../../../connectors/github/tests)에 있고 로컬 HTTP 대역으로만 돈다. 타입 검사와 테스트, 묶음 파일 비교는 `node scripts/checks/check-connectors.ts` 로 실행한다.

| 테스트 파일 | 보는 것 |
| --- | --- |
| `github.test.ts` | 연결과 토큰 통로, 저장소 목록, 이슈 찾기와 읽기, 라벨 목록 |
| `create-issue.test.ts` | 등록 뒤 다시 조회, 같은 제목 찾기, 답을 받지 못한 등록 |
| `write-tools.test.ts` | 댓글과 라벨 쓰기, 없는 라벨의 거절 |
| `pull-tools.test.ts` | PR 목록과 읽기, 바뀐 파일의 `patch` 자르기, 리뷰 종류 고정, 읽은 뒤 바뀐 PR 의 거절, diff 밖 줄과 빈 리뷰, 답을 받지 못한 리뷰 |
| `errors.test.ts` | 연결 방식마다의 저장소 판정과 오류 코드, 진단 줄, 허용 목록 밖 호출의 차단 |
| `bundle-stdio.test.ts` | 빌드한 entry 가 값 없이 떠서 선언과 같은 도구 목록을 낸다 |

품질 묶음 문항은 두지 않는다. 평가 전용 사용자에게 GitHub 연결이 없어 문항이 이 플러그인의 길을 타지 못한다(스펙 DECISION14).

## 실제 계정으로 확인하기

검사는 대역으로만 돈다. 실제 GitHub 으로 도는지는 소유자가 배포한 뒤, 그리고 GitHub REST API 의 변경 공지가 있을 때 사람 계정으로 확인한다.
2026-12-11 기능 검증 기준으로 설계의 "실제 계정으로 확인" 표는 아직 한 번도 돌리지 않았다. 스펙의 인수 조건 가운데 화면과 실제 GitHub 에서 보이는 것(연결됨 표시, 등록된 이슈와 리뷰, 작업 기록에 브라우저 호출이 없는 것)은 그 표로 확인한다. 등급을 실험에서 안정으로 올릴지는 그 확인 뒤 사용자가 정한다(스펙 DECISION13).
순서와 기대하는 것은 [설계](design.md)의 "실제 계정으로 확인" 이 갖는다. 그 앞에 사람이 할 일(App 권한 켜기, 운영 목록에 올리기, 앱 줄 넣기)은 [스펙](spec.md)의 "사람이 할 일" 이 갖는다.
운영자가 플러그인을 목록에 올리는 방법은 [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 "플러그인" 이 갖는다.
