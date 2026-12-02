# 커리어 근거 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 테스트가 만든 PDF, DOCX, MD | `cd connectors/career/plugin && bun run build && bun test scripts/local-bundle.test.ts` 와 `cd connectors/career/scripts && bun test evidence/extract.test.ts` | 저장소 밖 cwd 의 번들이 PDF·DOCX 를 Markdown 사본으로 바꾸고, 일반 ZIP 과 글 없는 PDF 를 거절한다 | 로컬 Bun | worker | 없음 | PR 전 |
| REQ2, REQ11 | `CAREER_EVIDENCE_DIR` 를 준 환경 | `bun test plugin-local/workspace.test.ts`, `local-bundle.test.ts` | `evidenceDir` 가 늘 `<작업 폴더>/evidence` 이고 `package check-sources` 가 없다 | 로컬 Bun | worker | 없음 | PR 전 |
| REQ3, REQ5 | 스킬 디렉터리 | `cd connectors/career/plugin && bun test scripts/agent-skills.test.ts` | 금지 패턴이 없고, 모든 `sandbox_env` 가 `CLAUDE_PLUGIN_ROOT` 하나이며, 네 스킬이 「청한 일에 필요한 정보」 를 읽는다 | 로컬 Bun | worker | 없음 | PR 전 |
| REQ1, REQ4, REQ5, REQ11 | 평가 사용자에 커리어 플러그인을 붙인 에이전트 | 관리자 「품질」 화면이나 `scripts/dev/run-eval.ts --bundle career-evidence` | 근거 없음 안내, 링크 근거 받기, 새 버전 질문, 시작 단계, 지우기 문항이 통과한다 | 운영 배포본 | 코디네이터 | 배포 | PR 뒤 |
| REQ3, REQ10 | 서로 다른 근거를 준 두 사용자 | 각 사용자로 근거 목록을 묻고 「에이전트 작업 폴더」 화면을 연다 | 각자 자기 근거만 보이고 지울 수 있다 | 운영 배포본 | 코디네이터 | 배포 | PR 뒤 |
