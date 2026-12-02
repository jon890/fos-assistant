# PR5 계획: GitHub 프로필 저장소와 공고 직무 필터

설계 [`design.md`](../../design.md) 의 "PR 나눔" 절이 정한 PR5(REQ6, REQ7)를 구현한다. 이 계획서는 구현 PR 에서 지운다.

## phase 1. GitHub 프로필 저장소(REQ6)

- `GithubProfileRepo` 가 도구 호출마다 `GET /user` 로 `login` 을 읽어 `<login>/<login>` 을 쓴다.
- `operator_env`, `.mcp.json` 의 `CAREER_GITHUB_PROFILE_REPO`, `CAREER_CONFIG` 를 지운다. 묶음 검사 스크립트의 시작 env 도 지운다.
- 403, 404 는 `CAREER_GITHUB_FORBIDDEN` 에 저장소 이름을 붙인다. 도구 설명과 `career-connector` 스킬이 저장소를 만들지 않고 안내하게 한다.
- 검사: `bun test ./src ./scripts`(커리어 plugin)의 GitHub 대역(`/user`, 403, 404, 계정 모양 검사).

## phase 2. 공고 직무 필터(REQ7)

- `policy/keywords.ts` 에 기술 직무 신호와 알려진 비기술 제목만 둔다. `policy/role.ts` 의 판정을 그 둘로 바꾼다.
- 토스의 리드 제외와 컬리의 서버 제목 조건을 걷는다.
- 판정 기준 `RULE-ROLE-FILTER` 를 바꾸고 `RULE-ROLE-FIT` 을 더한다. 옛 조건은 `career-evidence` 스킬이 역할 선호로 옮길지 묻는다.
- 품질 묶음 `career-evidence` 에 공고 직무 범위 문항을 더한다.
- 검사: `bun test .`(커리어 실행기)의 `role-regression.test.ts`, `policy.test.ts`, `validator.test.ts`.

## 끝

- 기능 README 와 `connector` README 의 오류 표를 맞추고 플러그인 버전을 올린다.
- `node scripts/dev/check-local.ts --fast`.
