# 사용자 프로필 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1, REQ9 | 처음 나누기를 끝낸(진행 상태 DONE) 사용자 | `UserProfileApiTest` 로 칸마다 저장, 다시 읽기, null 로 비우기, 상한 넘는 값 거절 | 저장한 값이 그대로 읽히고 DB 칸은 암호문, 비운 칸은 EMPTY, 거절 응답에 reason | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ1 | 진행 상태가 없는 새 사용자 | `UserProfileApiTest` 로 GET, PATCH, visit 호출 | active=false, PATCH 409 PROFILE_NOT_READY, autoOpen=false | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | 켜진 사용자 | `OnboardingVisitsTest` 와 API 테스트로 접속을 세 번, 단계 끝내기 | 첫 두 번 autoOpen, 세 번째 banner, 모두 끝내면 둘 다 거짓 | 단위와 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ3 | 켜진 사용자의 사람 turn 과 맡긴 실행 | `McpUserProfileToolTest` | 사람 turn 의 질문 글에 닿은 값만 바뀌고, 맡긴 실행과 질문에 없는 이름, 잘못된 날짜는 거절되고 프로필 그대로 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4, REQ10, REQ11 | 칸 값과 빈 칸, 건너뛴 칸 | `UserProfileInstructionsTest`, `ContextAssemblerTest` | 구역 줄과 빈 칸 기본 동작, 가장 긴 구역 1,000자 안, 대화 범위만 안내 줄, 꺼진 사용자는 구역 없음 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ5 | 말투와 이름이 다른 받는 사람 | `NoticeBodyTest`, 알림 생성 자리 테스트 | 문장 본문만 말투와 호칭을 따르고 이름표, 모델 글, 빈 본문은 그대로 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ6 | 두 사용자와 ADMIN | `UserProfileApiTest` | 응답은 늘 요청자 자신의 줄, 다른 사람 실행의 구역에 내 이름 없음 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 켜진 사용자의 memory_remember | `McpMemoryToolTest` 의 프로필 칸 사례 | 호칭 글은 status=profile_field, 같은 답의 두 번째 호출은 저장, 매운 음식은 저장 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ5 | 반말과 호칭을 정한 실제 사용자 | 다음 날 아침 브리핑 답과 푸시 확인 | 호칭과 반말 | 운영 | 코디네이터 | 배포 (PR2 로 켜진 사용자) | PR 뒤 |
