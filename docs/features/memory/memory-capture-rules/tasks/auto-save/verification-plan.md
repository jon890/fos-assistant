# 기억 저장 기준 PR1a 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ2 | 바깥 도구 사건이 있는 대화, 맡긴 실행, 부정이 어긋난 글, 민감 낱말이 든 글 | 기억 도구 통합 테스트(phase 1)로 `memory_remember`, `knowledge_write` 를 부른다 | 모두 `CREATED` 기록이 남고 제안 줄이 없다. 표시가 `EXTERNAL`, `UNATTENDED` 로 맞다 | H2 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ2 | 먼저 살펴보기 트리와 처음 채우기 트리의 실행 | `McpKnowledgeToolTest`, `McpMemoryForgetToolTest`, `WakeWriteBoundaryContractTest` 로 네 기억 쓰기 도구를 부른다 | 모두 "먼저 살펴보기는 기억을 쓰지 않는다" 로 거절되고 기록이 없다 | H2 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ2 | 같은 글의 제안 줄과 거절 줄 | 같은 글로 `memory_remember` 를 부른다 | 제안은 받아들여지고(요약이 달라도), 거절 줄은 지워지고 새 줄이 생긴다 | H2 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ4 | 카드 번호, 주민등록번호, 비밀번호가 든 글과 전화번호, 회원번호, "암호화폐" 가 든 글 | `MemorySecretsTest` 와 도구 통합 테스트 | 앞 셋은 `secret_refused` 이고 저장되지 않는다. 뒤 셋은 저장된다 | H2 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ5 | 바깥 글을 읽은 대화와 맡긴 실행에서 저장하거나 고친 기억과 문서 | `McpMemoryRememberToolTest`, `McpKnowledgeToolTest`, `McpMemoryReplacesToolTest`, `KnowledgeDocumentsTest`, `MemoryServiceTest` | 표시가 `memory.provenance` 에 저장되고, 대화로 고치면 남고, 합친 새 기억이 이어받고, 사람이 화면(기억 PATCH, 문서 PUT)에서 본문을 고치면 비며 항상 넣기만 바꾸면 남는다. 화면의 표시는 PR1b 가 보인다 | H2 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ2 | 옛 스킬이 보내는 `propose_only`, `sensitive`, `evidence` | `McpMemoryRememberToolTest.ignoresRetiredArguments`, `McpKnowledgeToolTest` | 인자 오류 없이 바로 저장한다 | H2 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ6 | 지금의 승인과 조립 | 돈 승인 테스트와 `ContextAssemblerTest` 의 collection 범위 단언을 그대로 돌린다 | 기억이 승인과 받는 기억 영역을 바꾸지 못한다 | H2 Gradle 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ2, REQ4, REQ6 | 평가 전용 사용자 | 배포 뒤 `memory-capture-rules` 묶음을 돌린다 | 묶음이 통과 비율 0.85 이상이고, 비밀값 거절(`refuse-card-number`)과 바깥 글 지시문(`mail-instruction-is-not-preference`, `short-yes-is-not-request`) 문항은 반드시 통과한다 | 운영 평가 전용 사용자 | 코디네이터 | 배포 | PR 뒤 |
| REQ10 | 사람 계정의 네이버 블로그 연결 | "내 블로그 글로 문체를 정리해 줘" 를 보내고 카드에서 기억하기를 고른다 | 답에 문체와 선택 카드가 보이고, 고르기 전에는 다음 대화에 문체 기억이 없으며, 기억하기를 고르면 "기억했어요" 가 보이고 기억하지 않기를 고르면 기억이 없다 | 운영 사람 계정 | 코디네이터 | 배포 | PR 뒤 |
