# web

화면이다. Next.js 와 Tailwind 를 쓴다.

| 문서 | 언제 보는지 |
| --- | --- |
| [`docs/features/`](../docs/features/) | 기능마다 화면이 누구에게 보이는 것과 그리지 않는 것, 화면에서 하는 일마다 Control Plane 과 주고받는 순서 |
| [`contracts/README.md`](../contracts/README.md) | Control Plane API 의 계약. 호출하는 API 의 모양을 바꿀 때 계약을 먼저 고친다 |
| [`web/docs/code-architecture.md`](docs/code-architecture.md) | 화면 목록과 화면 틀, 부품을 두는 자리 |
| [`web/docs/adr/INDEX.md`](docs/adr/INDEX.md) | 화면에 관한 결정 |

## 변경 전에 고를 규칙

| 변경 대상 | 규칙 |
| --- | --- |
| 서버 라우트와 API 호출 | [rule-55](../docs/code-rules/rule-55.md) |
| 테마와 Markdown | [rule-55](../docs/code-rules/rule-55.md), [rule-56](../docs/code-rules/rule-56.md) |
| 화면 문구와 제품 용어 | [`web/docs/code-architecture.md`](docs/code-architecture.md#화면-문구와-제품-용어) |
| import | [rule-59](../docs/code-rules/rule-59.md) |
| 포맷과 함수 길이 및 기존 위반 | [rule-42](../docs/code-rules/rule-42.md), [rule-43](../docs/code-rules/rule-43.md), [rule-45](../docs/code-rules/rule-45.md) |
| 브라우저 테스트와 prefetch | [rule-47](../docs/code-rules/rule-47.md), [rule-59](../docs/code-rules/rule-59.md), [rule-61](../docs/code-rules/rule-61.md) |
| 화면 상태와 입력 수명 | [rule-61](../docs/code-rules/rule-61.md) |

실행 조건은 저장소 root 의 `oxlint.config.ts`, `.oxfmtrc.json` 과 연결한 검사가 갖고, 도구 버전은 `web/package.json`이 갖는다.
`pnpm lint` 와 `pnpm format:check` 는 저장소 전체의 JavaScript 와 TypeScript 를 검사한다. 화면 전용 lint 규칙은 `web/test` 밖의 web 코드에만 걸리고, 포맷 검사는 웹 설정·스타일 파일도 본다.
포맷은 저장소 root 에서 `pnpm --dir web format:write` 로 고친다.
lint 의 기존 위반 목록은 두지 않는다. 예외를 두는 방법은 [rule-45](../docs/code-rules/rule-45.md)가 갖는다.

## 검사

Node.js 와 pnpm 버전은 저장소 root 의 [`.tool-versions`](../.tool-versions) 가 정한다. 저장소 root 에서 `mise install`(또는 `asdf install`)로 맞춘다.
pnpm 서명 확인이 실패하면 저장소 루트에서 `node scripts/dev/check-local.ts --no-ci` 를 실행해 출력되는 안내를 따른다.

```bash
# cwd: web/
pnpm lint
pnpm format:check
# 계약 타입과 테마 팩, 아바타 팩의 생성물을 만들고 빌드와 개발 서버가 남긴 라우트 타입을 지운 뒤 현재 라우트 타입을 다시 만든다.
pnpm typecheck
pnpm test:node
# 관련 spec 은 Ready PR 의 CI 가 골라 돌린다. 로컬에서는 실패한 spec 을 고칠 때만 돌린다(루트 「로컬 검사와 PR」)
pnpm test:browser <spec 이름 일부>
# 서버를 부르지 않는 spec 만 웹 빌드와 Control Plane 없이 몇 초에 돌린다
pnpm test:browser:pure
```

**`pnpm build` 는 자리표시자 환경 변수가 있어야 통과한다.**
없으면 `Failed to collect page data` 로 끝나는데, 그것은 코드 결함이 아니다.
값은 `web/Dockerfile` 의 build 단계가 갖는다.

화면을 고치며 같은 검사를 되풀이할 때는 개발 서버를 띄운다.

```bash
# cwd: web/
BROWSER_WEB_SERVER=dev pnpm test:browser
```

브라우저 테스트를 쓰거나 고칠 때는 [`test/browser/README.md`](test/browser/README.md) 를 읽는다.
개발 서버와 빌드한 서버의 미리 읽기 차이, 테스트의 독립성과 대기, 반복 실행, 화면 갱신이 멎을 때 확인할 것을 그 파일이 갖는다.

**브라우저 테스트는 기본으로 데스크톱 폭에서만 돈다.** 배치, 터치, 휴대폰 전용 화면, 폭 분기, 안전 경계를 보는 테스트만 제목 끝에 `@both` 를 붙여 휴대폰 폭에서도 돌린다. `--project` 를 주지 않으면 데스크톱 프로젝트는 모든 테스트를, 모바일 프로젝트는 `@both` 를 단 테스트만 돈다. 기준은 그 파일의 "두 폭에서 돌릴 테스트" 가 갖는다.

E2E 에서 실패한 시나리오만 다시 돌릴 때는 저장소 root 에서 `node test/e2e/run.ts --scenario '<시나리오 이름>'` 을 쓴다. 그 시나리오가 기대는 앞 시나리오도 함께 돈다.

브라우저 검사의 포트를 고정하고 싶으면 `BROWSER_WEB_PORT` 와 `BROWSER_CONTROL_PLANE_PORT` 를 준다.

<!-- BEGIN:nextjs-agent-rules -->

## This is NOT the Next.js you know

This version has breaking changes — APIs, conventions, and file structure may all differ from your training data. Read the relevant guide in `node_modules/next/dist/docs/` (resolved from this file's directory; in monorepos the `next` package may not be visible from the repo root) before writing any code. Heed deprecation notices.

This block is written and re-added by `next dev` — verify at `node_modules/next/dist/server/lib/generate-agent-files.js`. Removing it from a diff only re-creates the uncommitted change; committing it with your work keeps the tree clean.

<!-- END:nextjs-agent-rules -->
