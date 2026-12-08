# 기억 영역 응답 record 생성 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ6 | 이 브랜치의 checkout | `cd backend && ./gradlew :core:test --tests '*GeneratedResponseTypesTest'` | 기억 영역 계약의 경로를 맡은 컨트롤러 네 개의 응답 타입이 모두 `shared.contract.memory` 의 생성 타입이거나 본문 없는 응답이다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ6 | 이 브랜치의 checkout | `git grep -nE "record [A-Za-z]+(View|Item|Group|Revision)\(" -- backend/core/src/main/java/com/bifos/assistant/memory` | 기억 패키지의 presentation 에 직접 쓴 응답 record 가 없다 | 로컬 git | worker | 없음 | PR 전 |
| REQ6 | 이 브랜치의 checkout | `cd backend && ./gradlew test --tests '*MemoryResponseContractTest' --tests '*McpKnowledgeToolTest' --tests '*MemoryProfileMovingApiTest' --tests '*MemoryUseControllerTest'` | 생성 record 로 낸 응답이 계약과 맞아 응답 검사가 통과한다 | 로컬 Gradle, H2 | worker | 없음 | PR 전 |
| REQ6 | 이 브랜치의 checkout | `cd backend && ./gradlew archTest` | 생성 클래스를 넣은 채로 단순 이름 겹침(rule-78)과 패키지 규칙이 통과한다 | 로컬 Gradle | worker | 없음 | PR 전 |
| REQ6 | Docker 가 켜진 머신 | 저장소 root 를 repo 문맥으로 주어 백엔드 이미지를 빌드한다 | 이미지 빌드가 성공한다 | Docker | 코디네이터 | 없음 | PR 전 |
