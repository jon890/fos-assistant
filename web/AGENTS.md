# web

- 화면 상태와 입력 수명은 [화면 규칙](../docs/code-rules/rule-61.md)을 따른다. 화면 문구는 [제품 용어](docs/code-architecture.md#화면-문구와-제품-용어)에 맞춘다.

## 검사

- `web/`의 `pnpm lint`, `pnpm format:check`, `pnpm format:write`는 저장소 전체의 JavaScript와 TypeScript를 대상으로 한다. 기존 위반 목록을 만들지 않는다.
- `pnpm build`에는 [빌드 단계](Dockerfile)의 자리표시자 환경 변수가 필요하다.
- 브라우저 테스트를 바꾸기 전에 [실행 기준](test/browser/README.md)을 읽는다. 두 폭에서 확인할 테스트만 제목 끝에 `@both`를 붙인다.
- 실패한 검사만 `web/`에서 `pnpm test:browser <spec>`으로 재현한다. 개발 서버를 쓰려면 `BROWSER_WEB_SERVER=dev`를 붙인다. E2E는 루트에서 `node test/e2e/run.ts --scenario <이름>`을 실행한다.
