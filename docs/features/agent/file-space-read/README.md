# 비서가 "내 파일" 과 작업 폴더의 글을 읽기

상태: 구현됨

covers: `docs/features/agent/file-space-read/spec.md`, `docs/features/agent/file-space-read/design.md`, `backend/core/src/main/java/com/bifos/assistant/mcp/filespace/application/McpFileSpaceRead.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/filespace/domain/ToolResultSize.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpFileSpaceCalls.java`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/VaultFileTexts.java`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/domain/VaultTextDecoding.java`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/WorkFolderNotice.java`, `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentToolService.java`, `backend/core/src/main/resources/quality/bundles/file-space-read.json`

사용자와 대화하는 비서가 "내 파일" 에서 찾은 파일의 글을, 맡긴 일과 상관없이 읽고 답에 쓰는 기능이다. 에이전트 작업 폴더의 파일은 지금 있는 파일 도구로 읽고, 이 기능은 그 쓰임을 알려 주는 지침을 더한다. 요구와 결정은 [스펙](spec.md), 도구의 모양과 한 번에 읽는 양, 작업 폴더 단락은 [설계](design.md) 가 갖는다. 배포 뒤 확인은 품질 묶음 `file-space-read` 로 한다.
"내 파일" 에 넣고 찾는 길은 [파일 공간 스펙](../workspace/spec.md) 이 갖는다.

처음 볼 곳은 이렇다.

- 읽기 도구: `McpFileSpaceRead`(쓸 수 있는 에이전트 판정, 크기 맞추기, 결과 글), 링크와 인자 해석은 `McpFileSpaceCalls`
- 본문 풀기: `VaultFileTexts`(주인 확인 조회, 읽기 자리), 인코딩은 `VaultTextDecoding`
- 작업 폴더 단락: `WorkFolderNotice`, 파일 도구가 켜졌는지는 `AgentToolService.fileTools`

## 배포 뒤 확인

- 2026-12-10 품질 묶음 `file-space-read` 가 4/4 로 통과했다. 넣은 CSV 를 새 대화에서 찾아 읽고 합계 답하기, 긴 글 이어 읽기, 엑셀을 읽지 못한다고 답하기, 작업 폴더 메모 읽기를 평가 전용 사용자로 돌렸다.

## 남은 일

구현 PR 은 머지됐다. 남은 것은 운영 확인과 판정, 테스트 보강이다.

- 사람 계정으로 한 번 왕복: 사람이 대화에 첨부해 "내 파일" 에 넣은 실제 가계부(엑셀에서 내보낸 CP949 CSV)나 에이전트가 만든 HTML 글을 비서에게 읽어 답하게 해 본다. 묶음 문항은 비서가 셸로 만든 UTF-8 CSV 와 엑셀만 넣어, 첨부에서 온 파일과 CP949 풀기, HTML 의 보이는 글 뽑기를 운영에서 지나가지 않는다. 찾기와 합계 답하기처럼 묶음이 이미 본 흐름은 다시 보지 않는다.
- 이어 읽기의 운영 값: 긴 글 문항의 평가 기록에서 `file_space_read` 결과가 1,500자 미리보기로 바뀌지 않았는지와 그 실행의 입력 토큰 수를 본다. 그 값으로 한 답의 이어 읽기 세 번(설계 DECISION4, 측정 근거가 없는 시작값)을 확정하고 [설계](design.md) 의 "한 번에 읽는 양" 과 스펙 DECISION15 에 값과 근거를 적는다.
- 묶음 판정 보강: 긴 글 문항은 읽기가 한 번 성공하고 답에 6000 이 있는지만 본다. 미리보기가 와도 모델이 저장본을 파일 도구로 읽어 답하면 통과한다. 판정에 읽기 호출 횟수의 하한(두 번 이상)을 넣으려면 품질 판정기에 새 칸이 필요하다.
- 테스트 보강: 먼저 살펴보기와 예약 작업 turn 이 작업 폴더 단락을 받는지 직접 보는 테스트가 없다. `CheckTrigger.readsWorkFolder` 의 값을 계기마다 고정하는 단위 테스트 하나를 더한다.
