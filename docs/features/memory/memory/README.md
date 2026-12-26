# 기억

상태: 구현됨

에이전트가 실행할 때 받는 사용자의 기억을 남기고 고르고 보이는 기능이다.

부를 이름, 말투, 생일과 기념일, 사는 지역과 시간대, 직업과 회사는 [사용자 프로필](../user-profile/README.md) 이 원본이고, 같은 내용의 기억은 확인 전에는 그 칸 내용을 가린 글로만 실행에 들어가고, 사용자가 프로필에서 확인하면 기억에서 그 내용이 지워진다.

covers: `backend/core/src/main/java/com/bifos/assistant/memory/`, `web/src/components/memory/`, `web/src/app/memory/`, `web/src/components/chat/memory-*`, `web/src/components/chat/use-memory-*`, `web/packages/shared/src/lib/memory-api.ts`, `web/src/lib/memory-capture-api.ts`, `web/src/lib/memory-use-api.ts`, `hermes/plugins/fos-ctx/`

질문마다 요청자와 에이전트가 볼 수 있는 기억을 골라 실행에 넣고, 에이전트가 본문을 찾아 읽고 새 사실을 바로 남기며, 사람은 대화와 기억 화면(`/memory`)에서 보고 고치고 지운다.
기억 화면에서 영역을 고르고 제목이나 본문을 검색한다. 최근 수정순으로 보이는 카드를 누르면 그 자리에서 문서가 펼쳐진다. 제목 옆 "옮겨 오기"를 누르면 다른 서비스에 보낼 프롬프트와 복사 단추가 열리고, 그 답을 비서와의 대화에 붙여 넣어 기억해 달라고 요청하는 순서를 볼 수 있다.
조립과 검색, 남기기와 지우기, 정비 루프, 문맥 묶음, 회수 측정의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 남길 것의 기준은 [기억 저장 기준과 자동 정리](../memory-capture-rules/README.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 조립: `backend/core/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java`
- 남기는 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/memory/application/McpMemoryRemember.java`, 지식 문서는 `backend/core/src/main/java/com/bifos/assistant/mcp/tool/knowledge/application/McpKnowledgeWriteTool.java`
- 대화에 보이는 기록: `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/MemoryCaptureController.java`
- 정비 루프: `backend/core/src/main/java/com/bifos/assistant/memory/maintenance/application/MemoryMaintenanceJob.java`
- 기억 화면: `web/src/components/memory/`

## Memory 에서 아직 만들지 않은 것

아래는 아직 만들지 않았다. 스키마와 판정은 이미 받을 수 있게 되어 있다.

- 신원 항목의 들이기. 암호화와 문서 읽기 경계와 `identity` 권한을 운영에서 확인한 뒤에 연다. 조건은 [ADR-058](../../../adr/archive/ADR-058-기존-개인-지식-저장소는-주인이-검토한-묶음을-화면에서-올려-들여온다.md) 이 정했다
- `always_inject` 칸 제거

### 자동 기억 2단계

#310 의 2단계는 기억 사이의 연결과 질문에 맞는 기억을 싣는 것이다. 측정을 먼저 만들고 그 수치로 다음 단계로 간다.
단계마다 범위와 바뀌는 테이블과 클래스, 완료 조건은 그 ADR 의 "적용 범위" 가 갖는다. 아래 표의 절 이름은 [흐름 문서](flow.md) 의 절이다.

| 단계 | 내용 | 결정 |
| --- | --- | --- |
| 0 | 측정 세 층과 악화 금지 게이트, 실행 기록의 선택 근거 컬럼("Memory 회수 측정"). 서버의 임베딩 지연은 운영 저장소가 재고 결과 수치만 여기 적는다 | [ADR-20261015 / memory-eval-gate](../../../../backend/docs/adr/ADR-20261015-memory-eval-gate.md) |
| 1 | 임베딩 서비스와 질문 기반 하이브리드 선별(한국어 키워드와 의미, RRF). 그때의 개인 사실 구역(지금의 요약 구역)은 그대로였다 | [ADR-20261015 / memory-hybrid-selection](../../../../backend/docs/adr/ADR-20261015-memory-hybrid-selection.md) |
| 2 | `memory_link` 의 연결과 대체, 외부 글을 읽은 저장의 출처 기록. 연결 기능은 지웠고 대체만 `memory.superseded_by_memory_id` 로 남았다("기억의 대체") | [ADR-20261202 / memory-supersede](../../../adr/ADR-20261202-memory-supersede.md), [ADR-20261202 / table-drop-steps](../../../../backend/docs/adr/ADR-20261202-table-drop-steps.md) |
| 3 | "참고한 기억" 의 "관련 없음", "틀림" 단추와 정비 루프. 만들었다("참고한 기억의 단추", "정비 루프"). 제안 모드와 자동 보관 허락 표시(`archivable`)는 4 단계가 없앴다 | [ADR-20261015 / memory-maintenance](../../../adr/ADR-20261015-memory-maintenance.md) |
| 4 | 정비 규칙에 걸린 문서를 사람 확인 없이 바로 보관한다. 만들었다("정비 루프"). 정비 후보 화면과 자동 보관 허락 표시는 없앴다 | 같은 ADR 의 2026-12-04 개정, [기억 저장 기준 설계](../memory-capture-rules/design.md) 의 "자동 보관(PR3)" |

단계 1 의 운영 임베딩 실측(2026-10-16, BGE-M3 int8 ONNX, 1024토큰 상한)이다. 결과 수치만 적고 재는 방법은 운영 저장소가 갖는다.

| 항목 | 값 |
| --- | --- |
| 서비스 메모리 | 1.38GiB(상한 2GiB) |
| 질문 임베딩 | 첫 호출 38ms, 이후 p50 33ms, p95 62ms(100건). 대기 상한 400ms 를 유지한다 |
| 짧은 글 16개 묶음 | 285ms |
| 4,000자 글 16개 묶음 | 20.8초. 묶음 대기 상한 30초 안이다 |
| 5,000건 처음 채우기 | 약 6,500초(예상) |
