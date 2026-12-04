# 공통 지침 관리자 화면 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ8 | 관리자 세션, 한 절이 고친 상태인 목록 응답 | `web/test/browser/admin-shared-instructions.spec.ts` 의 메뉴와 목록 검사, `web/test/browser/admin-area.spec.ts` 의 메뉴 순서 검사 | "비서 설정" 아래 "공통 지침" 줄, 절마다 한 줄, 고친 절은 "고침" 과 고친 사람 이름 | 브라우저 테스트(웹과 H2 Control Plane, 응답 바꿔 끼움) | worker | 없음 | PR 전 |
| REQ8 | MEMBER 세션 | `web/test/browser/admin-area.spec.ts` 의 MEMBER 돌려보내기 검사에 더한 `/admin/instructions` | 관리자 화면에 들어가지 못함 | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ8 | 읽지 못한 줄이 있는 그룹 | 목록 응답을 500 `SHARED_INSTRUCTION_UNREADABLE` 로 바꿔 끼운 브라우저 검사, 백엔드 `SharedInstructionAdminTest` 의 깨진 줄 검사 | 읽지 못한 절이 있다는 안내와 다시 읽기 | 브라우저 테스트, 백엔드 통합 테스트(H2) | worker | 없음 | PR 전 |
| REQ9 | "정리된 결과", "연결 카드", "답변 형식" 절 응답 | 브라우저 검사에서 세 절을 열고 글을 100자 늘려 저장 | 앞 둘만 경고, "+100자", 저장 요청이 나가고 상태 "고침" | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ10 | 이력 버전 셋이 있는 절, 저장 409 응답 | 브라우저 검사에서 버전을 골라 비교하고 되돌리기, 저장이 409 일 때 편집 영역 확인. 줄 비교는 `web/test/unit/line-diff.test.ts`, 라우트의 경로와 본문과 409 전달은 `web/test/node/shared-instructions-route.test.ts` | 더한 줄과 뺀 줄 구분, `toRevision` 요청, 409 뒤 쓰던 글이 남고 지금 글과의 비교, 다시 저장의 `revision` 이 다시 읽은 값, 라우트가 설계의 Control Plane 경로로 보냄 | 브라우저 테스트, node 테스트 | worker | 없음 | PR 전 |
| REQ11 | 상태 `DEFAULT_CHANGED` 인 절 응답 | 브라우저 검사에서 절을 열고 두 단추를 차례로 누름 | 세 글 비교와 두 단추, `ADOPT`, `KEEP` 요청 뒤 표시가 사라짐 | 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ12 | 고친 절이 없는 그룹과 한 절을 고친 그룹 | 백엔드 `SharedInstructionAdminTest` 의 미리보기 검사(범위별 절 수 14, 11, 8, 고친 글 포함), `SharedInstructionRunTest` 의 실행 지침 비교, `web/test/node/shared-instructions-route.test.ts` 의 preview 라우트와 `scope` 400, 브라우저의 전체 미리보기 검사 | 범위마다 실행 순서대로의 글과 글자 수, 실행 지침과 같은 글, 실행마다 바뀌는 지시를 넣지 않는다는 안내 | 백엔드 통합 테스트(H2), node 테스트, 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ13 | 짝 묶음이 있는 절과 없는 절 | 백엔드 테스트의 짝 묶음 id 존재 검사, 브라우저 검사의 평가 시작 창 | `service-concepts` 만 골라진 창과 그 묶음만 담은 시작 요청, 결과가 품질 화면에 보인다는 이미 도는 평가 안내와 링크, 짝 없는 절은 품질 화면 링크만 | 백엔드 통합 테스트, 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ13 | 배포된 화면, 평가 사용자 준비됨 | `remote-verification.md` 의 행 | 품질 화면 평가 기록에 서비스 개념 묶음 평가 한 줄 | 운영 화면 | 코디네이터 | 배포 | PR 뒤 |
