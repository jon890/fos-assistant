# memory-capture-pr2c 검증 계획

| 요구 | 확인 |
| --- | --- |
| REQ9 한 목록과 이력 | `memory.spec.ts`: 기억과 지식 문서가 한 목록에 보이고, 이력 보기가 버전을 보이며 지운 버전은 "지움" 과 날짜만 보인다 |
| REQ7 보관과 되살리기 | `memory.spec.ts`: 보관하면 "보관한 것" 으로 옮기고 되살리면 돌아온다 |
| REQ8 합치기 되돌리기 | `memory.spec.ts`: `merge` 가 있는 줄의 "합치기 되돌리기" 가 되돌리기 API 를 부르고 목록을 다시 읽는다 |
| REQ5 출처별 지우기 | `memory.spec.ts`: 표시가 있는 줄이 있을 때만 단추가 보이고, 지운 뒤 "n개를 지웠어요" 와 되돌리기가 그 번호로 되돌린다 |

명령(cwd: `web/`): `pnpm lint`, `pnpm typecheck`, `pnpm test:node`, `pnpm test:browser memory.spec.ts memory-document.spec.ts memory-maintenance.spec.ts`(데스크톱과 모바일). 저장소 root 에서 `node scripts/dev/check-local.ts --fast`.
