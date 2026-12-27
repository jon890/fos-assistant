# 파일 공간 기능

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/workspace/`, `web/src/components/workspace/`, `web/src/app/admin/workspaces/`, `web/src/app/files/`, `web/packages/shared/src/lib/workspace-api.ts`, `web/packages/shared/src/lib/workspace-file.ts`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/`, `web/src/components/files/`, `web/src/components/media/`, `web/src/app/api/artifact-vault/`, `web/src/app/api/workspace/`, `web/src/lib/artifact-vault-api.ts`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/file/application/McpFileSpacePut.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/file/application/McpFileSpaceSearch.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/file/application/port/SandboxFiles.java`, `web/src/components/chat/artifact/put-files.tsx`, `web/src/lib/put-file.ts`

사용자가 비서가 내준 파일을 "내 파일" 에서 찾고, 에이전트의 실행 공간("에이전트 작업 폴더")에 있는 파일을 열어 보는 기능이다.
`/files` 는 "내 파일" 이고 최근 사진 두 줄과 그 아래의 파일 목록을 한 화면에 둔다. 사진의 "모두 보기" 는 날짜별 격자(`/files?view=photos`)를 연다. 검색과 대화 필터, 만든 에이전트 고르기는 사진과 파일에 함께, 종류 고르기는 파일에만 적용한다. 사진을 누르면 화면을 채운 큰 사진 보기가 열리고, "선택" 으로 사진과 파일 여러 개를 골라 한꺼번에 지운다. 작업 폴더는 그 머리의 링크로 들어가는 `/files/workspace` 다. 폴더나 파일을 가리키는 옛 `/files?path=…` 주소는 작업 폴더의 같은 자리로 넘어간다.
작업 폴더 목록과 미리보기, 지우기, "내 파일로 가져오기", 보관함에 넣기와 자동 보관의 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 변경은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 작업 폴더 읽기와 지우기: `backend/core/src/main/java/com/bifos/assistant/workspace/application/service/WorkspaceService.java`, `backend/core/src/main/java/com/bifos/assistant/workspace/application/service/WorkspaceSandboxFiles.java`
- 보관함("내 파일"): `backend/core/src/main/java/com/bifos/assistant/chat/artifact/`
- 에이전트가 보관함에 넣고 찾는 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/file/application/McpFileSpacePut.java`, `McpFileSpaceSearch.java`
- 화면: 작업 폴더는 `web/src/components/workspace/`, 내 파일은 `web/src/components/files/`

## 정한 규칙

- **대화를 지워도 보관본은 남는다**: 사용자가 간직하려고 넣은 파일이라 대화의 수명을 따르지 않는다. (사용자 2026-10-13)
- **용량이 차면 새 파일만 거절한다**: 이미 넣은 파일을 스스로 지우지 않는다. 한 사람이 쓰는 양의 상한은 `assistant.artifact-vault` 설정이 갖는다. (사용자 2026-10-13)
- **자동 보관은 늘 켜 둔다**: 끌 수 있으면 대화에는 있고 "내 파일" 에는 없는 파일이 생긴다. (사용자 2026-11-19)
- **지운 파일은 스스로 되살리지 않는다**: 자동 보관은 사용자가 지운 같은 파일을 다시 넣지 않는다. 사용자가 직접 보관하거나 에이전트에게 넣어 달라고 하면 다시 넣는다. (2026-11-01)
- **찾기는 혼자 쓰는 에이전트에서만 된다**: 여러 사람이 쓰는 에이전트의 작업 폴더로 파일 제목이 옮겨지지 않게 한다. 찾기는 링크만 주고 본문은 주지 않는다. (2026-12-08)
- **만든 에이전트를 추측하지 않는다**: 가릴 수 없는 파일은 비워 두고 "모든 에이전트" 에서만 보인다. 고를 에이전트는 파일에서 뽑으므로 에이전트를 더해도 코드를 고치지 않는다. (사용자 2026-12-27)

## 남은 운영 확인

품질 묶음 `workspace` 는 찾기 도구(넣고 찾기, 없는 파일 찾기)와 "내 파일로 가져오기" 를 본다.
가져오기는 문항 `import-workspace-file` 이 에이전트에게 작업 폴더 맨 위에 파일을 만들게 한 뒤, 평가 실행기가 화면과 같은 서비스로 가져오기를 누르고 "내 파일" 의 그 항목이 작업 폴더에서 왔는지 판정한다(스펙 REQ21, [평가 문항이 화면 단추를 누르기](../../admin/eval-screen-actions/README.md)).
배포 뒤 묶음 평가 결과는 `workspace` 3/3 이고 `import-workspace-file` 도 통과했다(2026-12-11, #1710 배포 뒤). 그 뒤 #1737 이 이 문항의 파일 이름을 실행마다 다르게 바꿨으므로, #1737 배포 뒤 묶음을 한 번 더 돌려 확인한다.
아래는 묶음이 보지 못해 사람 계정으로 한 번씩 왕복해 확인한다.

- 실제 브라우저와 기기에서 "모두 보기" 의 날짜별 격자와 큰 사진 보기, 골라 지우기를 본다.
- 실제 모델이 "내 파일에 가져다 놔 줘" 같은 말을 알아듣고 `file_space_put` 을 부르는지 본다. 묶음은 넣은 뒤 찾기까지만 판정한다.
