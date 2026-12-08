# PR3c: 작업 폴더에서 가져오기 화면

스펙 REQ21 의 화면 쪽이다. 서버 계약은 PR3b 가 정했다(`POST /api/v1/workspace/import`, 줄의 `importable`, 항목의 `fromWorkspace`).
이 계획서는 구현 PR 에서 지운다.

## 작업

1. 서버 라우트 `web/src/app/api/workspace/import/route.ts` 가 `path` 하나만 Control Plane 에 옮긴다(rule-55).
2. `@fos/shared` 의 `workspace-api.ts` 에 `importWorkspaceFile` 과 응답 타입을 더한다.
3. 작업 폴더 목록(`workspace-entry-list.tsx`)이 `importable` 인 줄에만 "내 파일로 가져오기" 를 그린다. 상태와 안내는 새 파일 `use-entry-import.tsx` 가 갖는다. 한 번에 하나만 보낸다.
4. 결과 안내: 가져옴은 "내 파일에서 보기" 링크(`/files?item=<id>`), `already` 는 이미 있다는 안내, 오류 코드마다 사용자 말.
5. "내 파일" 의 줄과 큰 사진 보기가 `fromWorkspace` 이면 대화 자리에 누를 수 없는 "작업 폴더에서 가져옴" 을 그린다.
6. 문서: `flow.md` 의 줄의 동작과 가져오기의 답 표, "아직 하지 않는 것" 정리, `design.md` 의 REQ21(화면) 줄.

## 검증

- `pnpm lint`, `pnpm typecheck`, `pnpm format:check`
- `pnpm test:browser workspace-import my-files` 를 데스크톱과 모바일로
- 저장소 root 에서 `node scripts/dev/check-local.ts --fast`
