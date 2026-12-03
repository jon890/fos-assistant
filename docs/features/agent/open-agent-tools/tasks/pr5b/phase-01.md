# Phase 01. Control Plane 이 셸 명령을 실행 전에 작업 기록에 남긴다

**Execution profile**: standard

## 목표

도구 판정(`/internal/hermes/tool-guard`)이 셸 계열 호출을 허용하기 직전에 작업 기록 한 줄을 커밋하고, 커밋하지 못하면 막는다.

**범위 외**: fos-ctx 가 인자를 보내는 쪽(phase 02), 비밀값 꺼내기(phase 03), 사건 트리의 셸 허용 순서(PR3).

## 컨텍스트

**요구사항**: REQ12

**근거 문서**: `docs/features/agent/open-agent-tools/design.md` 의 "PR5 작업 기록" 쓰기 계약 표의 셸 행, "셸 명령 원문의 전달", "배포 순서", `docs/adr/ADR-20261203-work-log.md`

- 플러그인 쓰기 기록(`connector/action/application/ConnectorWorkLogs.java`)과 같은 모양으로 쓴다. 맥락은 `orchestration/application/WorkLogContexts.of(execution)`, 키는 `hook:` 앞붙임이라 실행 마무리(`WorkLogResults.settleUnfinished`)가 남은 줄을 `UNKNOWN` 으로 채운다.
- 셸 계열 이름은 `hermes/tests/hermes_contract.py` 의 `terminal`, `file`, `code_execution` toolset 이다(`terminal`, `process_manage`, `read_file`, `write_file`, `patch`, `search_files`, `execute_code`). `read_file`, `search_files` 는 기록하지 않는다(설계 DECISION3).
- `EventToolGuard` 는 읽기 전용 트랜잭션이라 기록은 새 트랜잭션(`REQUIRES_NEW`)에서 커밋한다.

## 의도 메모

- 결과 채우기는 hook 의 도구 호출 끝(`PluginCallEnded`)으로 한다. 그 사건은 사용자를 모르므로 저장소에 키만으로 빈 결과를 채우는 갱신 하나를 더한다. 키에 토큰이 증명한 profile 이 들어가 다른 profile 의 줄을 채우지 못한다.
- 옛 서명(v1)의 셸 호출은 원문 없이 줄을 쓴다(설계 "호환").
- 판정이 실행을 풀지 못한 셸 계열 호출은 그 session 이 Control Plane 대화의 것이면 막는다.

## 작업 항목

### 1. `mcp/application/dto/ToolGuardRequest.java`

- `v` 가 1 이면 지금 서명, 2 면 `v2-tool-guard` 와 같은 다섯 줄 뒤에 `args` 글의 SHA-256, 전체 바이트 수(없으면 빈 글), 전체 SHA-256(없으면 빈 글)을 이은 서명을 확인한다.
- v2 의 `args` 는 문자열이고 UTF-8 64 KiB 를 넘지 않는다. `args_bytes`, `args_sha256` 는 함께 있거나 함께 없다.
- 레코드에 `args`, `argsBytes`, `argsSha256` 을 더한다. v1 은 모두 null 이다.

### 2. `orchestration/application/ShellWorkLogs.java`(신규)

셸 계열 이름 목록과 기록하는 이름 목록, `record(execution, profile, root, session, toolCallId, tool, args...)`(`REQUIRES_NEW`), `PluginCallEnded` 듣기로 결과 채우기. 요약은 "실행 공간에서 명령을 실행했다", 대상은 "실행 공간", 원문은 `ToolDetailRedactor.redactArguments` 로 가린다.

### 3. `orchestration/application/EventToolGuard.java`

판정이 허용이고 기록하는 셸 이름이면 `ShellWorkLogs.record` 를 부르고, 예외면 막는다. 실행을 풀지 못한 셸 계열 호출은 `ConversationRepository.existsSession` 이 참이면 막는다.

### 4. `worklog` 의 원문 앞부분 받기와 키로 결과 채우기

`WorkLogEntry` 에 이미 자른 원문의 전체 바이트 수와 SHA-256 칸을 더하고 `WorkLogWriter.pack` 이 그 칸이 있으면 `{"head", "bytes", "sha256"}` 으로 봉인한다. `WorkLogRepository.settleByKey` 와 `WorkLogResults.settleByKey` 를 더하고 `WorkLogPlacementTest` 의 목록을 고친다.

### 5. 테스트

- `ShellWorkLogEndpointTest`(신규, 실제 HTTP 와 DB): v1 과 v2 서명 수락, 인자 해시가 다르면 거절, 상한 초과 거절, 그리고 허용한 `terminal` 호출에 줄이 있고 원문이 봉인됨, 기록 실패면 막음, `read_file` 은 줄 없음, 막힌 판정은 줄 없음, 풀지 못한 셸 호출이 대화 session 이면 막음.
- `WorkLogWriterTest`: 자른 원문의 봉인 모양.

## 검증

```bash
cd backend && ./gradlew test --tests '*ToolGuard*' --tests '*ShellWorkLog*' --tests '*WorkLog*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/application/dto/ToolGuardRequest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/ToolGuardController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/EventToolGuard.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/ShellWorkLogs.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ConversationRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/worklog/` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/ShellWorkLogEndpointTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/ToolGuardControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/worklog/WorkLogWriterTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/WorkLogPlacementTest.java` | 수정 |
