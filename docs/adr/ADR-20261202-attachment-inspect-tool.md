## ADR-20261202 / attachment-inspect-tool: 지난 사진의 원본은 지금 실행에 묶인 plugin 도구가 이미지 결과로 다시 읽는다

- **status**: `accepted`
- **decision-type**: `architecture`
- **areas**: `security`
- Date: 2026-12-02
- **현재 규칙의 원본**: [`docs/features/chat/attachment/README.md`](../features/chat/attachment/README.md). 한도 값과 증명의 서명 형식, 오류 코드도 이 문서와 그 covers 코드가 갖는다
- **결정**: 같은 대화의 지난 사진 원본은 `fos-ctx` 가 공식 `register_tool` 로 등록한 도구 `attachment_inspect` 가 이미지 결과로 돌려준다. 호출 권한은 hook 이 서명한 증명으로 지금 실행에 묶고, 지난 실행의 증명은 쓰지 못한다. 입력은 첨부 번호와 영역뿐이며 경로와 URL 을 받지 않는다. 보낸 메시지에 묶인 첨부만 읽는다. 결과가 한도를 넘으면 줄인 결과를 성공으로 숨기지 않고 오류로 영역 지정을 요구한다. 줄인 개요는 명시적으로 요청할 때만 준다
- **옮겨 온 곳**: [ADR-20261010 / attachment-inspect](archive/ADR-20261010-attachment-inspect.md) 의 결정 가운데 오래 남길 것만 옮겼다. 원본의 당시 맥락과 작업 기록은 원본에 남는다

### 맥락

사용자는 한 대화에서 여러 장의 사진을 보내고, 뒤의 turn 에서 지난 사진의 작은 글자나 가격, 품번을 다시 묻는다.
에이전트가 사용자에게 다시 올려 달라고 하지 않고 원본을 직접 봐야 한다.
Hermes core 는 고치지 않는다는 [ADR-001](ADR-001-hermes를-런타임으로-두고-core를-고치지-않는다.md) 안에서 길을 골랐다.
고정한 Hermes 버전의 tool executor 와 Responses adapter 는 plugin 도구가 돌려준 이미지 목록을 모델의 native 이미지 입력으로 옮긴다.

### 대안 기각

- **MCP 도구가 ImageContent 로 돌려준다**: Hermes 가 MCP ImageContent 를 표시용 글로 바꿔 모델이 픽셀을 받지 못한다.
- **대화의 사진 30장 원본을 매 turn 한꺼번에 넣는다**: 요청 본문과 반복 입력 비용이 늘고 실패 복구도 복잡해진다.
- **줄인 사본의 경로만 다시 읽게 한다**: 작은 글자의 원본 정보를 복구하지 못한다.
- **Control Plane 이 짧은 grant 를 발급한다**: HTTP 왕복이 두 번 필요하다. 지금 실행의 시작 시각에 묶인 hook 증명을 먼저 쓴다.

### 결과

- 얻는 것: 사용자가 다시 올리지 않아도 에이전트가 지난 사진의 원본이나 필요한 영역을 본다. 권한이 지금 실행과 보낸 메시지의 첨부에 묶여, 경로를 받아 임의 파일을 읽는 길이 없다.
- 감당할 것: hook 증명의 시각을 검사하므로 두 서버의 시계가 맞아야 한다. 한도를 넘는 큰 사진은 개요를 거쳐 영역을 다시 조회하는 왕복이 는다. provider 가 도구 결과의 이미지를 실제로 받는지는 로컬 검사로 보지 못하고 배포 뒤 실제 왕복으로 확인한다.
