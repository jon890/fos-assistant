# GitHub 플러그인

상태: 구현됨

covers: `connectors/github/`

비서가 브라우저 화면을 조작하지 않고 GitHub API 로 이슈를 검색, 조회, 등록하고 고치고 닫으며 댓글과 라벨을 다루고, PR 을 읽고 댓글 종류의 리뷰와 리뷰 답글을 달며, 연결한 계정의 프로필 README 를 고치는 범용 플러그인의 개발 문서다.
이슈 도구와 같은 App 을 쓰는 연결의 해제(PR1), 그 해제의 안내 문구(PR1 화면), 코드 리뷰 도구(PR2)를 모두 구현했다.
`/feedback` 은 둘째 스킬 `feedback` 이 같은 이슈 도구로 비서의 불편을 우리 저장소에 올리는 기능이다([흐름](flow.md#비서의-불편을-이슈로-올리기)).
연결부터 이슈 등록까지의 흐름과 도구 정책, 권한, 보안 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 코드: [`connectors/github/`](../../../../connectors/github). 선언은 `connectors/github/assistant.json`, 전용 테스트는 [`tests/`](../../../../connectors/github/tests)
- 사용자 안내: [GitHub 플러그인 README](../../../../connectors/github/README.md)
- 요구와 결정: [스펙](spec.md). 도구의 인자와 결과, 같은 제목 찾기, 오류 코드, PR 나눔: [설계](design.md)
- 계정 연결은 [플러그인 계정 연결 단추](../connector-oauth/README.md) 의 GitHub App 연결을 그대로 쓴다. 같은 App 을 쓰는 연결의 해제는 그 [설계](../connector-oauth/design.md)의 "취소 범위" 가 갖는다
- 플러그인 공통 계약은 [플러그인 만들기](../../../../connectors/README.md), [플러그인 연결](../connector/flow.md), [플러그인 도구 정책](../connector-policy/flow.md) 이 갖는다

## 서버와 검사

TypeScript 서버를 의존성까지 `dist/github-mcp.js` 하나로 묶는다. 생성 entry는 Git에서 추적하지 않고 실행 파일은 Bun 이다.
빌드와 묶음 검사는 다른 플러그인과 같이 공용 `connectors/core/bundle/plugin-build.ts` 와 `connectors/core/bundle/plugin-check-bundle.ts` 를 쓴다.
전용 테스트는 [`tests/`](../../../../connectors/github/tests)에 있고 로컬 HTTP 대역으로만 돈다. 타입 검사와 테스트, 묶음 파일 비교는 `node scripts/checks/plugins/check-connectors.ts` 로 실행한다.

| 테스트 파일 | 보는 것 |
| --- | --- |
| `github.test.ts` | 연결과 토큰 통로, 저장소 목록, 이슈 찾기와 읽기, 라벨 목록 |
| `create-issue.test.ts` | 등록 뒤 다시 조회, 같은 제목 찾기, 답을 받지 못한 등록 |
| `write-tools.test.ts` | 댓글과 라벨 쓰기, 없는 라벨의 거절, 이슈 고치기와 닫기, 라벨 만들기 |
| `pull-tools.test.ts` | PR 목록과 읽기, 바뀐 파일의 `patch` 자르기, 리뷰 종류 고정, 읽은 뒤 바뀐 PR 의 거절, 줄 댓글 읽기와 답글, diff 밖 줄과 빈 리뷰, 답을 받지 못한 리뷰 |
| `profile-tools.test.ts` | 프로필 README 읽기와 고치기, 프로필 저장소에만 가는 쓰기, 읽은 뒤 바뀐 저장소의 거절, 응답을 잃은 branch 이동, Contents 권한 오류, 글 파일 읽기와 자르기 |
| `errors.test.ts` | 연결 방식마다의 저장소 판정과 오류 코드, 진단 줄, 허용 목록 밖 호출의 차단 |
| `skills.test.ts` | 스킬 둘의 앞머리, `feedback` 설명의 앞 60자, 지침이 적은 도구가 선언에 있는지 |
| `bundle-stdio.test.ts` | 빌드한 entry 가 값 없이 떠서 선언과 같은 도구 목록을 낸다 |

품질 묶음 문항은 두지 않는다. 평가 전용 사용자에게 GitHub 연결이 없어 문항이 이 플러그인의 길을 타지 못한다(스펙 DECISION14). `/feedback` 은 로컬 스택의 가짜 GitHub 으로 실제 모델을 돌려 본다([설계](design.md#feedback-을-대역으로-확인)).

## 실제 계정으로 확인하기

검사는 대역으로 돈다. GitHub REST API 의 변경 공지가 있거나 사용자가 문제를 알렸을 때 사람 계정으로 점검한다. 기능의 완료 조건은 아니다.
2026-12-12 점검에서 찾은 첨부 읽기, 라벨 후보 안내, 등록 전 계획 카드, 기존 리뷰 조회의 문제를 고쳤다. 등급은 2026-12-22 사용자 결정으로 안정이다(스펙 DECISION13).
순서와 기대하는 것은 [설계](design.md)의 "실제 계정으로 확인" 이 갖는다. 그 앞에 사람이 할 일(App 권한 켜기, 배포, 앱 줄 넣기)은 [스펙](spec.md)의 "사람이 할 일" 이 갖는다.
플러그인이 운영 목록에 드는 규칙은 [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 "플러그인" 이 갖는다.
