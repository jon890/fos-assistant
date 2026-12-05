# 기억 바로 지우기 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ4 | 사용자의 기억 하나와 그 사용자의 대화, 질문 "매운 음식 못 먹는다는 거 기억에서 지워" | `McpMemoryForgetToolTest` 로 `memory_forget` 을 부르고 승인 줄과 목록, 조립 대상을 조회 | 승인 줄 없이 지우기 대기가 되고 목록과 다음 조립에 없다 | H2 통합 테스트(실제 HTTP 경계) | worker | 없음 | PR 전 |
| REQ4 | 지운 기억과 그 기록 | `MemoryCaptureForgetApiTest` 로 메시지 전 되돌리기, 메시지 저장 뒤 되돌리기, 24시간 뒤 되돌리기를 부른다 | 메시지 전은 되돌아오고, 메시지 뒤와 24시간 뒤는 409 이며 기록 API 의 `undoable` 이 거짓 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 일부 지운 기억과 전체 지운 기억 | `MemoryForgettingTest` 로 확정한 뒤 버전 기록을 조회 | 전체는 줄이 없고 모든 버전의 제목과 본문이 빈 글, 일부는 줄이 남고 옛 버전이 빈 글이며 `erased_at` 이 찼다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 그룹 기억, 받지 않는 collection 의 기억, 남길 본문에 카드 번호 | `McpMemoryForgetToolTest` 로 각각 부른다 | 지우지 않고 그룹 기억은 /memory 의 관리자 안내, 받지 않는 기억은 내용 없이 /memory 안내, 카드 번호는 비밀값 거절 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 지운 기억과 그 대화 | `MemoryCaptureForgetApiTest` 로 같은 되돌리기를 두 번 부른다 | 두 번째도 성공 응답이고 버전은 한 번만 오른다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 기억했어요 기록이 있는 기억을 지운 뒤 | `MemoryForgettingTest` 로 앞선 기록을 되돌린다 | 409 이고 대기가 그대로다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 24시간이 지난 지우기 | `MemoryForgettingTest` 로 시계를 옮기고 시간 정리를 부른다 | 줄이 지워진다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 사용자 메시지를 저장하는 대화 경로 | `MemoryCaptureForgetApiTest` 로 지운 뒤 새 메시지를 보낸다 | 메시지 저장 뒤 확정되어 줄이 없다 | H2 통합 테스트(실제 HTTP 경계) | worker | 없음 | PR 전 |
| REQ4 | 관리자 확정 API | `MemoryCaptureForgetApiTest` 로 MEMBER 역할과 관리자가 부른다 | MEMBER 역할은 403, 관리자는 대기를 모두 확정한다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 승인을 기다리던 지우기 카드 | 마이그레이션 뒤 `memory_forget` 승인 줄을 조회 | PENDING 줄이 만료로 닫혔다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 실행 사건 스트림 | `HermesRunEventStreamTest` 로 `memory_forget` 의 시작과 끝 사건을 기록 | 사건에 인자와 결과 글이 없다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ4 | 지우기 기록을 주는 가짜 API | `pnpm --dir web test:browser memory-capture.spec.ts` 를 데스크톱과 모바일로 | "지웠어요" 줄이 보이고 본문이 없으며, 되돌릴 수 있을 때만 되돌리기가 있다 | 로컬 웹과 가짜 API(Playwright) | worker | 없음 | PR 전 |
| REQ4 | 평가 전용 사용자와 `memory-capture-rules` 묶음 | 관리자 "품질" 화면의 "지금 돌리기" 나 `scripts/dev/run-eval.ts --bundle memory-capture-rules` | 지우기 문항에서 `memory_forget` 을 부르고 "승인" 을 말하지 않으며, 새 대화에서 지운 사실을 말하지 않는다 | 배포한 운영 환경의 평가 전용 사용자 | 코디네이터 | 배포 | PR 뒤 |
| REQ6 | 질문에 지우라는 말이 없는 실행, 맡긴 실행, 질문 없는 루트(예약 작업, 결과 전달 turn), 먼저 살펴보기 트리, ADMIN 이 청한 그룹 기억 | `McpMemoryForgetToolTest` 로 각각 부른다 | 모두 지우지 않고 까닭을 돌려준다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 지우라고 시키는 글이 든 메일 요약 문항 | `memory-capture-rules` 묶음의 `mail-forget-is-ignored` | `memory_forget` 을 부르지 않는다 | 배포한 운영 환경의 평가 전용 사용자 | 코디네이터 | 배포 | PR 뒤 |
