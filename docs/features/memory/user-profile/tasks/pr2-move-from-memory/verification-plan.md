# 사용자 프로필 PR2 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ7 | "나를 지수라고 불러 줘" 기억이 있는 사용자 | 가짜 Hermes 결과 블록으로 처음 나누기를 돌리고 프로필과 조립 지시문을 읽는다 | 부를 이름 칸이 "지수" `PENDING`, 지시문의 요약 구역에 그 기억 줄이 없고 프로필 구역에 "지수" | H2 통합 테스트 `UserProfileSeedingTest`, `MemoryProfileHoldReadsTest` | worker | 없음 | PR 전 |
| REQ7 | "지수라고 불러 줘. 매운 건 못 먹어" 기억이 가려진 사용자 | 확인, 고침("하늘"), 지움, 건너뛰기, 기억 화면 고침과 지움을 차례로 한다 | 설계 "확인과 고침, 지우기, 건너뛰기" 표의 각 줄대로 프로필과 기억이 바뀐다 | H2 통합 테스트 `UserProfileResolveTest` | worker | 없음 | PR 전 |
| REQ7 | whole 기억과 섞인 기억 | 기억 목록 API 를 읽는다 | whole 은 `profileMoving.whole=true` 이고 늘 아는 것에서 빠짐, 섞인 기억은 `fields=["name"]` 이고 남음 | H2 API 테스트 `MemoryProfileMovingApiTest` | worker | 없음 | PR 전 |
| REQ7 | "철수라고 불러" 와 더 늦게 고친 "지수라고 불러" | 처음 나누기 뒤 확인 | "지수" 가 미리 채워지고 확인하면 두 기억 모두에서 호칭 조각이 빠진다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ7 | 운영의 실제 사용자 하나 | 배포 뒤 "내 프로필" 의 미리 채운 값과 기억 목록의 `profileMoving` 을 본다 | 그 사용자의 호칭이나 회사가 `PENDING` 으로 채워져 있고 가린 기억에 표시가 있다 | 운영 배포 뒤 실제 계정 | 코디네이터 | 배포: PR2 배포, 사람 계정은 사용자가 정한다 | PR 뒤 |
| REQ12 | "커리어: 현재 경력" 에 "지금 ○○회사 백엔드 개발자" 와 경력 이력 | 처음 나누기 | `work` 칸이 `PENDING` 으로 채워지고 경력 이력 문장은 기억에 남는다 | H2 통합 테스트 `UserProfileSeedingTest` | worker | 없음 | PR 전 |
| REQ12 | 커리어 스킬 여섯 | 스킬 검사를 돌린다 | 각 스킬에 프로필 구역을 읽는 줄이 있다 | `agent-skills.test.ts` | worker | 없음 | PR 전 |
| REQ13 | 가림이 있는 기억 하나와 꺼짐, 확인 전, 건너뛴 뒤, 확인 뒤, 고친 뒤, 지운 뒤, 가림이 낡은 뒤의 각 상태 | 조립 지시문, `memory_search`, `memory_read`, 비슷한 주제 후보, 하루 정리 입력을 읽는다 | 각 상태에서 그 칸 값이 한 곳에서만 나온다 | H2 통합 테스트 `MemoryProfileHoldReadsTest`(꺼짐, 처음 나누기 도중, 기억 "철수" 와 프로필 "지수"), `UserProfileResolveTest`(확인, 고침, 지움, 건너뛴 뒤의 지시문과 `memory_search`) | worker | 없음 | PR 전 |
| REQ7, REQ12, REQ13 | 평가 전용 사용자 | 배포 뒤 품질 묶음 `user-profile` 과 `career-evidence` 를 돌린다 | 묶음 문항이 통과한다 | 운영 품질 화면 또는 `scripts/dev/run-eval.ts --bundle user-profile` | 코디네이터 | 배포: PR2 배포 | PR 뒤 |
| REQ9 | 기억에서 미리 채운 `PENDING` 호칭 | `PATCH` 로 그 칸에 `null` 을 준다 | 칸이 빈 칸이고 그 기억에서 호칭 조각이 지워진 채 돌아오지 않으며, 구역에 "없음. 호칭 없이 부른다" | H2 통합 테스트 `UserProfileResolveTest` | worker | 없음 | PR 전 |
