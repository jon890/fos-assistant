# 기억 저장 기준 PR2b 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ8 | 같은 collection 의 쓰는 중 기억 둘 | `memory_remember` 에 `replaces` 로 둘을 주어 합친 뒤 목록과 조립을 보고, 기록을 되돌린 뒤 다시 보고, 다른 경우 24시간 뒤 정리를 돌린다(`MemoryMergeTest`) | 합친 뒤 옛 둘은 목록과 조립에 없고 지우기 대기다. 되돌리면 옛 둘이 돌아오고 새 문서는 없다. 시간 정리 뒤 옛 둘은 줄이 없고 버전 값이 비며 다른 문서의 `[[옛 key]]` 는 새 key 로 바뀐다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 같은 key 를 넘겨받는 지식 문서 합치기 | `knowledge_write` 에 옛 문서의 key 와 `replaces` 를 주고, 합친 문서를 화면 API 로 지운다(`MemoryMergeTest`) | 새 문서가 옛 key 를 갖고, 합친 문서를 지우면 옛 문서도 지워져 돌아오지 않는다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 하루 정리 트리의 실행 | 그 트리 실행으로 허용 목록 밖 Control Plane 도구, 플러그인 도구, 내장 도구, `web_search` 를 부르고, 아침 브리핑과 사건 트리의 `web_search` 를 부른다(`MemoryOrganizeGuardTest`) | 하루 정리 트리의 호출은 모두 막히고, 아침 브리핑과 사건 트리의 `web_search` 는 허용된다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 두 collection 의 기억과 제안, 다른 사용자의 기억 | 하루 정리 트리에서 다른 collection 을 읽고 쓰고, 출처 없는 새 쓰기, 하루 상한 10 을 넘는 합치기, 제안 처리를 부른다(`McpMemoryOrganizeWriteTest`) | 다른 collection 과 그룹 기억은 읽히지 않고, 출처 없는 새 쓰기는 거절되며, 11번째 합치기는 상한 문구로 거절되고 제안 처리는 세지 않는다. 제안을 옮긴 문서는 `CLEANUP` 과 제안의 출처 표시를 이어받는다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 비밀값 든 기억, 거절 줄, 옛 대체 줄, 남은 제안이 있는 사용자 | 실행기를 고정 시계로 여러 차례 돌리고 가짜 Hermes 로 실행을 성공, 실패시킨다(`MemoryOrganizeRunnerTest`) | 코드 단계가 비밀값을 `[지움]` 으로 바꾸고 비밀값만 있던 줄은 지우며 짧은 사실은 남긴다. 거절 줄과 옛 대체 줄이 지워진다. collection 마다 하루 한 번 돌고 실패는 그날 세 번까지 다시 연다. 성공했을 때만 남은 제안이 지워지고 그날 알림 줄은 하나다. 스위치가 꺼져 있으면 열지 않는다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 정리 실행 하나 | 실행기로 열고 성공, 실패로 끝낸 뒤 자리 정리기를 돌린다(`MemoryOrganizeRunnerTest`) | 실행이 새 점검 자리에서 열리고, 끝나면 그 자리가 닫혀 가짜 Hermes 에 그 session 의 지우기 호출이 간다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 새 기준에 맞는 사용자, 고칠 것이 열한 개인 사용자 | 실행기를 고정 시계로 이틀 돌린다(`MemoryOrganizeRunnerTest`, `McpMemoryOrganizeWriteTest`) | 바뀐 것이 없으면 알림 줄이 없다. 그날 바뀐 것은 10개이고 다음 날 그 collection 이 다시 골라진다. 다른 collection 에는 쓰지 못한다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | fos-ctx 의 안전 목록 바깥 도구 | 같은 session 으로 `web_search` 를 두 번 부르고, 막는 답과 404 답을 흉내 낸다(`hermes/tests/test_fos_ctx_outward_guard.py`) | session 마다 처음 한 번만 묻고 허용을 기억한다. 막는 답, 오류, 토큰 없음이면 막고 404 만 통과한다 | Python 단위 테스트 | worker | 없음 | PR 전 |
| REQ2 | 남은 제안이 있는 사용자 | `POST /api/v1/memories/{id}/accept`, `reject` 를 부르고 대화의 기억 기록 API 를 본다(`MemoryControllerTest`) | 두 경로가 없고(404 나 405), 대화 기록에 제안 줄이 나오지 않는다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | 남은 제안이 있는 사용자 | 나를 기다리는 카드 목록을 읽는다(`MemoryProposalCandidates` 를 쓰는 attention 테스트) | 남은 제안 카드가 없다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | 남은 제안이 있는 사용자 | `/memory` 와 대화 화면을 데스크톱과 모바일로 연다(`pnpm --dir web test:browser memory.spec.ts`) | 검토할 기억 절과 제안 수 표시, 받아들이기 단추가 없다 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ8 | 배포된 Control Plane 과 fos-ctx, 스위치 켬 | 실제 사용자 하나의 다음 날 `/memory` 와 기본 대화 알림 줄을 본다 | 합친 문서와 알림 줄 하나가 있다 | 운영 | 코디네이터 | 배포(fos-ctx 배포와 스위치 켜기) | PR 뒤 |
