# 비서가 "내 파일" 과 작업 폴더의 글을 읽기

상태: 구현됨

covers: `docs/features/agent/file-space-read/spec.md`, `docs/features/agent/file-space-read/design.md`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/file/application/McpFileSpaceRead.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/domain/ToolResultSize.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/tool/file/application/dto/FileSpaceReadArguments.java`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/VaultFileTexts.java`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/service/VaultDocumentCopies.java`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/domain/VaultTextDecoding.java`, `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/WorkFolderNotice.java`, `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentToolService.java`, `backend/quality/src/main/resources/quality/bundles/file-space-read.json`

사용자와 대화하는 비서가 "내 파일" 에서 찾은 파일의 글을, 맡긴 일과 상관없이 읽고 답에 쓰는 기능이다. PDF, 엑셀, 워드, 파워포인트는 서버가 풀지 않고 대화 첨부처럼 실행 공간에 놓아 비서가 파일 도구나 셸로 읽는다. 에이전트 작업 폴더의 파일은 지금 있는 파일 도구로 읽고, 이 기능은 그 쓰임을 알려 주는 지침을 더한다. 요구와 결정은 [스펙](spec.md), 도구의 모양과 한 번에 읽는 양, 작업 폴더 단락은 [설계](design.md) 가 갖는다. 배포 뒤 확인은 품질 묶음 `file-space-read` 로 한다.

파일 도구나 셸이 켜진 개인 에이전트는 사용자가 작업 폴더에 파일을 만들어 달라고 하면 `/workspace/` 에 직접 쓴다. 대화에 붙이는 결과물에는 결과물 폴더의 저장 규칙을 적용한다. 작업 폴더에 파일이 생기는지는 품질 묶음 `workspace` 의 `write-workspace-file` 문항으로 확인한다.
"내 파일" 에 넣고 찾는 길은 [파일 공간 스펙](../workspace/spec.md) 이 갖는다.

처음 볼 곳은 이렇다.

- 읽기 도구: `McpFileSpaceRead`(링크 해석, 쓸 수 있는 에이전트 판정, 크기 맞추기, 결과 글), 인자는 `FileSpaceReadArguments`
- 본문 풀기: `VaultFileTexts`(주인 확인 조회, 읽기 자리), 인코딩은 `VaultTextDecoding`
- 문서 놓기와 지우기: `VaultDocumentCopies`. 파일을 쓰는 일은 첨부의 `DraftImageCopies` 가 한다
- 작업 폴더 단락: `WorkFolderNotice`, 파일 도구가 켜졌는지는 `AgentToolService.fileTools`

## 정한 규칙

- **읽을 수 있는 에이전트**: 요청자 혼자 쓰는 에이전트만 "내 파일" 을 읽는다. 여러 사람이 쓰는 에이전트의 작업 폴더로 내용이 옮겨지지 않게 한다. (사용자 2026-12-09)
- **읽을 수 있는 실행**: 비서 본인, 비서가 일을 맡긴 에이전트, 예약 작업, 먼저 살펴보기에서 똑같이 읽는다. 찾기는 되는데 읽기만 막히면 "매일 아침 가계부 보고 알려 줘" 같은 일을 할 수 없다. (사용자 2026-12-09)
- **읽지 못하는 실행**: 권한 밖 기억을 읽는 정리와 프로필 처음 나누기는 격리한다. 지금 범위는 [스펙](spec.md) 의 DECISION17 이 갖는다.
- **글이 밖으로 나갈 위험은 감수한다**: 웹 글에 속은 에이전트가 읽은 글을 검색어나 주소, 셸 명령에 넣어 밖으로 보낼 수 있고, 이것을 막는 장치는 없다. 맡은 에이전트는 작업 폴더의 파일을 이미 읽을 수 있어 "내 파일" 만 막아도 위험이 크게 줄지 않는다. (사용자 2026-12-09)
- **읽은 글은 바깥 글로 다룬다**: 읽은 글을 바깥 글로 감싸고, 읽기 도구를 부른 대화는 바깥 글을 읽은 대화로 친다. 파일 안의 글이 지시처럼 쓰이지 않게 한다. (2026-12-09)

- **읽으려고 놓은 문서는 하루만 둔다**: 마지막으로 읽은 지 하루가 지난 뒤의 첨부 정리가 지우고, 원본이나 대화를 지우면 함께 지운다. "내 파일" 은 암호화해 두므로 평문 사본을 오래 남기지 않는다. (2026-12-28)

막지 않는 흐름은 [흐름 판정 표](../../connectors/connector-policy/flow.md#흐름-판정-표) 의 RF-23 에 적어 둔다. 밖으로 나가는 글을 판정하는 장치가 생기면 이 규칙도 그 장치로 옮긴다.

## 배포 뒤 확인

- 2026-12-28 에 엑셀 문항을 "읽지 못한다" 에서 "경로로 받아 심은 값을 답한다"(`excel-read`)로 바꾸고 옛 문항 `excel-unsupported` 는 쉬게 했다. 아직 실제 LLM 으로 돌리지 않았다.
- 2026-12-10 품질 묶음 `file-space-read` 가 4/4 로 통과했다. 넣은 CSV 를 새 대화에서 찾아 읽고 합계 답하기, 긴 글 이어 읽기, 엑셀을 읽지 못한다고 답하기, 작업 폴더 메모 읽기를 평가 전용 사용자로 돌렸다.
- 2026-12-10 첨부 파일과 HTML 문항을 더한 뒤 묶음이 6/6 으로 통과했다. 이 두 문항이 사람 계정 왕복을 대신한다(사용자 결정 2026-12-10). `attached-cp949-csv` 는 엑셀에서 내보낸 꼴의 CP949 지출 기록을 첨부해 "내 파일" 에 넣고 새 대화에서 한글 항목 이름을 묻는다. `put-html-visible-text` 는 `script` 와 `style` 안에 숨은 낱말이 있는 HTML 을 넣고, 새 대화의 답에 보이는 본문의 낱말은 있고 숨은 낱말은 없는지 본다. HTML 은 대화 첨부가 받지 않는 형식이라 비서가 만든 파일로 넣는다.
  CP949 풀기(`VaultTextDecoding`)는 묶음이 아니라 단위 테스트 `VaultTextDecodingTest` 가 본다. 대화 첨부는 CP949 CSV 를 올리는 순간 UTF-8 로 바꿔 저장해서(`AttachmentDocuments.acceptBody`), 첨부에서 온 파일은 "내 파일" 읽기에서 CP949 풀기를 지나가지 않기 때문이다. 묶음은 첨부에서 온 파일이 새 대화에서 깨지지 않고 읽히는 길을 본다.
- 긴 글 문항(`long-file-continue`)은 마지막 차례에 `file_space_read` 가 두 번 이상 성공해야 통과한다(`lastTurnToolMinCalls`). 미리보기를 받은 모델이 저장본을 파일 도구로 읽어 답해도 통과하던 빈틈을 막는다. 2026-12-10 평가에서 이 기준으로 통과했고, 약 68초에 약 0.78달러가 들었다. 이 측정으로 한 답의 이어 읽기 세 번(설계 DECISION4)을 그대로 확정했다([설계](design.md) 의 "한 번에 읽는 양").
- 먼저 살펴보기 turn 이 계기마다 작업 폴더 단락을 받는지는 `ProactiveCheckRunWorkFolderTest` 가, 자동 turn 의 기본값은 `CheckTurnTest` 가 고정한다.
