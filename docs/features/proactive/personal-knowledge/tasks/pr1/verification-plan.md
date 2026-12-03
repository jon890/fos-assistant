# 개인 지식 그래프 PR1 가 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 같은 그룹 두 사용자, 한 사용자의 지식 문서 | 두 사용자로 문서 목록과 조립을 읽는다(`KnowledgeCollectionTest`) | 주인만 문서를 본다 | MySQL Testcontainers 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | 바깥 글을 읽지 않은 사람 turn | `knowledge_write` 를 부르고 기록과 다음 조립을 본다(`McpKnowledgeToolTest`), 기록을 되돌린다(`KnowledgeDocumentsTest`) | 문서가 바로 생기고 `CREATED` 기록, 되돌리면 조립에 없다 | MySQL Testcontainers 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | 평가 전용 사용자 | 기능 묶음 `personal-knowledge` 를 돌린다 | 문항 통과 비율이 기준 이상 | 배포한 운영 서비스 | 코디네이터 | 배포(가와 나) | PR 뒤 |
| REQ3 | 받아들인 지식 문서 하나 | 고치기 제안 전후로 조립과 key 를 본다(`KnowledgeDocumentsTest`), 도구 목록과 `memory_remember` 거절(`McpKnowledgeToolTest`) | 받아들이기 전 옛 문서만, 뒤 새 문서만 실리고 key 가 옮겨 갔다. 지식 밖 문서를 쓰는 도구가 없다 | MySQL Testcontainers 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | `knowledge` 를 붙이지 않은 에이전트 | 그 에이전트로 조립한다(`KnowledgeCollectionTest`) | 그 사용자의 지식 문서가 색인에 있고 다른 사용자 것은 없다 | MySQL Testcontainers 통합 테스트 | worker | 없음 | PR 전 |
| REQ5 | 그룹 관리자 | 그룹 범위 `knowledge` 기억 생성을 요청한다(`KnowledgeCollectionTest`) | `VALIDATION_FAILED` | MySQL Testcontainers 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 받아들인 지식 문서 | `knowledge_archive` 바로 보관과 제안(`KnowledgeDocumentsTest`, `McpKnowledgeToolTest`) | 보관한 문서가 조립과 `memory_read` 에서 빠지고 되돌리면 돌아온다 | MySQL Testcontainers 통합 테스트 | worker | 없음 | PR 전 |
