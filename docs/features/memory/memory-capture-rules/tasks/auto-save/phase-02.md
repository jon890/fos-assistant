# Phase 02. 비밀값 막기

**Execution profile**: standard

## 목표

신분번호, 계좌와 카드 번호, 비밀번호와 PIN 은 사용자가 요청해도 기억하지 않는다. Control Plane 이 저장 전에 모양으로 막는다.

**범위 외**: 이미 저장된 비밀값 치우기(PR2 하루 정리), `memory_forget` 의 남길 본문 검사(PR1b).

## 컨텍스트

**요구사항**: REQ4(비밀값 부분)

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "비밀값 막기", 스펙 DECISION43

## 의도 메모

- 전화번호(`01X-XXXX-XXXX`), 주소, 회원번호는 비밀값이 아니다. 모양이 겹치지 않게 둔다
- 검사는 지시를 놓친 경우를 막는 마지막 자리다. 지시에도 같은 규칙을 적는다(phase 4)
- 화면에서 사람이 쓰는 글은 검사하지 않는다

## 작업 항목

### 1. `backend/src/main/java/com/bifos/assistant/memory/domain/MemorySecrets.java`

`static boolean present(String... texts)`. 판정 표는 설계 "비밀값 막기" 의 표가 원본이다.

- 주민등록번호와 외국인등록번호: 생년월일 6자리, 선택 하이픈, 성별 자리 1에서 8, 6자리
- 운전면허번호: `NN-NN-NNNNNN-NN`
- 여권번호: "여권" 근처의 영문 한두 자와 숫자 7자리나 8자리
- 카드 번호: 공백과 하이픈을 뺀 13자리부터 19자리 가운데 Luhn 통과
- 계좌 번호: "계좌", "통장", 은행 이름 근처에서 하이픈 포함 숫자 10자리 이상
- 비밀번호와 PIN: "비밀번호", "비번", "패스워드", "password", "PIN", "핀번호" 뒤 구분 표지(`:`, `=`, "는", "은", "이")와 값. "암호" 는 낱말 하나일 때만

### 2. 저장 서비스

`MemoryCaptureService.remember` 와 `KnowledgeDocuments.write` 가 제목, 요약, 본문에 비밀값이 있으면 저장하지 않고 결과 `SECRET_REFUSED` 를 낸다. 기록 상한에 세지 않는다(상한 검사보다 먼저 본다).

### 3. 도구 결과 `McpMemoryRemember`, `McpKnowledgeTools`

`isError` 없이 `status=secret_refused` 와 "비밀값은 기억하지 않는다. 까닭을 말하고, 로그인 정보는 외부 서비스 연결이나 브라우저의 로그인 저장에 두라고 안내한다" 를 돌려준다. `McpToolService.SECRET_REFUSED` 글을 `success` 로 내고 글 첫머리에 `status=secret_refused` 를 둔다.

### 4. 테스트

- `MemorySecretsTest`: 여섯 종류를 잡고, 전화번호, 주소, 회원번호("회원번호 1234567890"), "암호화폐 투자 중", "암호화" 를 잡지 않는다
- 도구 통합 테스트: Luhn 을 통과하는 카드 번호가 든 본문은 `memory_remember` 와 `knowledge_write` 모두 저장되지 않고 `secret_refused` 이며 기록이 없다. 숫자 없는 "카드 번호를 바꿨어" 와 회원번호는 저장된다

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*MemorySecrets*' --tests '*MemoryCapture*' --tests '*KnowledgeDocument*' --tests '*McpMemory*' --tests '*McpKnowledge*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/memory/domain/MemorySecrets.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/MemoryRememberOutcome.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeResult.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/domain/MemorySecretsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryRememberToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpKnowledgeToolTest.java` | 수정 |
