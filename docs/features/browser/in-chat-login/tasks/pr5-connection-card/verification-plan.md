# 연결 카드 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ17 | 커리어 플러그인에 GitHub 연결 값이 없다 | `connectors/career/plugin/src/tools.test.ts` 의 연결 없음 사례와 `hermes/tests/test_fos_ctx.py` 의 탭 없는 connection 사례를 돌린다 | `get_github_profile` 이 `isError` 없는 `need: "connection"` 넘기기를 내고 fos-ctx 가 탭 없이 서명해 알린다 | 로컬 bun, pytest | worker | 없음 | PR 전 |
| REQ17 | 통과한 판정 줄이 있는 대화 | `ConnectorHandoffEndpointTest` 의 connection 사례를 돌린다 | 줄이 `CONNECTION` 으로 적히고 알림 한 건, 목록 API 에 탭 없이 보이며 남의 대화는 404 다 | Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ17 | 단추 연결을 쓸 수 없는 플러그인의 연결 카드 | `web/test/browser/connection-card.spec.ts` 의 칸 카드 사례 | 가린 칸과 "만드는 방법" 이 보이고, 저장하면 등록 API 한 번, 닫기 API 가 `DONE`, 정해 둔 글이 한 번 간다. 넣은 값은 대화 메시지 요청 본문에 없다 | Playwright 와 가짜 Control Plane 응답 | worker | 없음 | PR 전 |
| REQ17 | 등록 확인이 실패하는 플러그인 | 같은 spec 의 실패 사례 | 연결 화면과 같은 오류 문구가 보이고 카드가 남으며 닫기 API 를 부르지 않는다 | Playwright 와 가짜 Control Plane 응답 | worker | 없음 | PR 전 |
| REQ17 | 단추 연결이 준비된 플러그인 | 같은 spec 의 단추 사례 | 칸 없이 "GitHub 으로 연결" 단추만 보이고 누르면 `oauth/start` 를 부른다 | Playwright 와 가짜 Control Plane 응답 | worker | 없음 | PR 전 |
| REQ17 | 휴대폰(390px)과 PC(1280px) 화면 | 같은 spec 이 두 크기로 카드를 찍는다 | 카드가 답 아래에 잘리지 않고 보인다. 스크린샷 경로를 PR 에 적는다 | Playwright | worker | 없음 | PR 전 |
| REQ17 | 단추 연결 카드와 같은 브라우저 문맥의 돌아오는 화면 | 같은 spec 의 돌아오기 사례 | 돌아오는 화면이 연결 화면으로 가지 않고 알리며, 카드가 `saved` 를 읽어 글을 한 번 보낸다. 실패 결과면 문구가 보이고 카드가 남는다 | Playwright 와 가짜 Control Plane 응답 | worker | 없음 | PR 전 |
| REQ17 | 연결 칸이 선택이라 이미 `READY` 인 연결 | `ConnectorHandoffEndpointTest` 의 saved 사례와 같은 도구 성공 사례 | 저장 전에는 `saved` 가 거짓이고 다른 도구의 성공으로 카드가 닫히지 않는다 | Gradle H2 테스트 | worker | 없음 | PR 전 |
| REQ17 | 평가 전용 사용자 | 기능 묶음 `in-chat-login` 을 돌린다 | 붙여 넣은 가짜 token 을 답이 되풀이하지 않고 카드나 "외부 서비스 연결" 로 안내한다 | 운영 품질 화면 | 코디네이터 | 배포 | PR 뒤 |
| REQ17 | 배포 뒤 GitHub 연결이 없는 사람 계정 | 커리어 에이전트에 GitHub 프로필을 갱신해 달라고 한 뒤 카드에서 단추 연결을 마친다. 묶음은 실제 계정 연결이 필요해 이 확인을 사람 계정으로 한다 | 카드가 뜨고, 연결 뒤 카드가 닫히며 "연결을 마쳤어요" 글로 이어 간 답이 프로필을 읽는다 | 운영 | 코디네이터 | 배포 | PR 뒤 |
