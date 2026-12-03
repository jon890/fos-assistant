# Phase 02. fos-ctx 가 connection 을 알리고 커리어 플러그인이 GitHub 연결이 없으면 connection 넘기기를 낸다

**Execution profile**: standard

## 목표

fos-ctx 가 탭 없는 `connection` 을 Control Plane 에 알리고, 커리어 플러그인의 `get_github_profile` 이 GitHub 연결이 없거나 거절되면 오류 대신 `connection` 넘기기 결과를 낸다. 선언에 칸마다 "만드는 방법"(`guide`)을 더한다.

**범위 외**: 승인을 거쳐 Control Plane 이 실행하는 `update_github_profile` 은 지금처럼 오류를 낸다. 승인 실행의 결과는 fos-ctx 를 지나지 않고, 넘기기 모양을 성공 결과로 내면 승인 줄이 성공으로 적힌다. `check_connection` 은 연결 확인 도구라 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ17

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR5 연결 칸을 대화에서 받기", `docs/adr/ADR-20261111-connector-handoff.md`, `connectors/README.md` 의 "assistant.json"

- fos-ctx 의 어휘는 `hermes/plugins/fos-ctx/handoff.py` 의 `NEEDS`, `TABLESS_NEEDS` 다. 서비스 이름을 모른다(rule-65).
- 배포 순서는 Control Plane, fos-ctx, 플러그인이다. 앞의 것만 올라가 있으면 모르는 값을 보내지 않거나 Control Plane 이 거절하고, 모델은 결과의 안내 글만 받는다(rule-66).
- 커리어 플러그인의 넘기기 결과 모양은 `connectors/career/plugin/src/wanted/tools.ts` 의 `login`, `humanBrowser` 를 따른다. 넘기기는 `isError` 없는 결과다.
- `get_github_profile` 은 `connectors/career/plugin/src/tools.ts` 의 `CareerTools.call` 에서 `requireGithub().read()` 를 부른다. 연결이 없으면 `CAREER_GITHUB_NOT_CONFIGURED`, token 이 거절되면 `CAREER_GITHUB_UNAUTHORIZED` 다. 두 코드는 `assistant.json` 의 `errors` 에 선언돼 있다.
- 플러그인 버전과 바뀐 점은 `connectors/README.md` 의 "버전과 바뀐 점" 을 따른다.

## 작업 항목

### 1. fos-ctx

`handoff.py` 의 `NEEDS` 와 `TABLESS_NEEDS` 에 `connection` 을 더하고 주석을 고친다. `hermes/tests/test_fos_ctx.py` 에 탭 없는 `connection` 을 알리는 사례와, 탭 없는 다른 단계(`login`)는 여전히 보내지 않는 사례를 더한다. `hermes/plugins/fos-ctx/README.md` 의 넘기기 절에 `connection` 을 적는다.

### 2. 커리어 플러그인

- `get_github_profile` 이 두 코드의 `CareerError` 를 받으면 `{status: "HUMAN_ACTION_REQUIRED", message, handoff: {code, need: "connection"}}` 를 낸다. `message` 는 끝나지 않았고 결과가 없으며, 대화의 연결 카드에서 연결을 마칠 때까지 다시 부르지 말고 token 을 대화에 쓰라고 하지 말라는 뜻이다. 진단 줄(`logToolFailure`)은 지금처럼 남긴다.
- `assistant.json` 의 `github_token` 칸에 `guide`(GitHub fine-grained token 을 만드는 화면 주소와, 계정 이름과 같은 저장소 하나에 Contents 읽기와 쓰기 권한을 고른다는 짧은 글)를 더한다.
- `package.json` 의 버전을 올리고 `CHANGELOG.md` 에 사용자에게 보이는 바뀐 점을 적는다. 배포 묶음의 `plugin.json` 버전이 있으면 맞춘다.
- `tools.test.ts`: 연결이 없으면 `get_github_profile` 이 `connection` 넘기기이고 `update_github_profile` 은 지금처럼 `CAREER_GITHUB_NOT_CONFIGURED` 오류다. 401 이면 `get_github_profile` 이 `connection` 넘기기다.

- 에이전트용 스킬 `connectors/career/plugin/agent-skills/career-connector/SKILL.md` 의 연결 확인 절을 바꾼다. 지금은 `check_connection` 이 `not_configured` 면 "외부 서비스 연결" 화면으로 보내라고 해서, 성공 결과라 넘기기가 생기지 않고 카드가 뜨지 않는다. `not_configured` 이면 `get_github_profile` 을 불러 대화의 연결 카드를 띄우고, 연결 값을 대화로 받지 않게 한다. `assistant.json` 의 `get_github_profile` 설명도 연결이 없으면 연결 카드를 띄운다고 바꾼다. `tool-metadata.test.ts` 나 `scripts/` 의 선언 테스트가 설명을 보면 함께 고친다.
- `.claude-plugin/plugin.json` 의 버전을 `package.json` 과 맞춘다.

### 3. `connectors/README.md`

`fields[].guide` 행을 "assistant.json" 표에 더하고, 넘기기 단락에 탭 없는 `connection`(연결 칸이 비었거나 서비스가 거절)을 더한다.

## 검증

```bash
cd hermes && python3 -m pytest tests/test_fos_ctx.py -q
cd connectors/career/plugin && bun install --frozen-lockfile && bun run typecheck && bun run build && bun test src/tools.test.ts src/wanted/tools.test.ts src/tool-metadata.test.ts scripts
cd connectors && bun test package.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `hermes/plugins/fos-ctx/handoff.py` | 수정 |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `hermes/plugins/fos-ctx/plugin.yaml` | 수정 (1.24.0) |
| `hermes/tests/test_fos_ctx.py` | 수정 |
| `connectors/career/plugin/src/tools.ts` | 수정 |
| `connectors/career/plugin/src/tools.test.ts` | 수정 |
| `connectors/career/plugin/src/server.ts` | 수정 (MCP 서버 버전) |
| `connectors/career/plugin/src/server.test.ts` | 수정 (통로 실패의 연결 넘기기) |
| `connectors/career/plugin/scripts/agent-skills.test.ts` | 수정 (스킬 연결 확인 절) |
| `connectors/career/plugin/assistant.json` | 수정 |
| `connectors/career/plugin/package.json` | 수정 |
| `connectors/career/plugin/CHANGELOG.md` | 수정 |
| `connectors/career/plugin/.claude-plugin/plugin.json` | 수정 |
| `connectors/career/plugin/agent-skills/career-connector/SKILL.md` | 수정 |
| `connectors/README.md` | 수정 |
