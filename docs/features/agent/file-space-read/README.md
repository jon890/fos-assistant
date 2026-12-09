# 비서가 "내 파일" 과 작업 폴더의 글을 읽기

상태: 구현됨

covers: `docs/features/agent/file-space-read/spec.md`, `backend/core/src/main/java/com/bifos/assistant/mcp/filespace/application/McpFileSpaceRead.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/filespace/domain/ToolResultSize.java`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/VaultFileTexts.java`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/domain/VaultTextDecoding.java`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/WorkFolderNotice.java`, `backend/core/src/main/resources/quality/bundles/file-space-read.json`

사용자와 대화하는 비서가 "내 파일" 에서 찾은 파일의 글을, 맡긴 일과 상관없이 읽고 답에 쓰는 기능이다. 에이전트 작업 폴더의 파일은 지금 있는 파일 도구로 읽고, 이 기능은 그 쓰임을 알려 주는 지침을 더한다. 요구와 결정은 [스펙](spec.md), 도구의 모양과 한 번에 읽는 양, 작업 폴더 단락은 [설계](design.md) 가 갖는다. 배포 뒤 확인은 품질 묶음 `file-space-read` 로 한다.
"내 파일" 에 넣고 찾는 길은 [파일 공간 스펙](../workspace/spec.md) 이 갖는다.
