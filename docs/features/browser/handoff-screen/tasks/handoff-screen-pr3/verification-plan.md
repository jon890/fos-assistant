# 넘겨받은 화면 3번 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ7 | 대화가 있는 실행과 로그인 화면 탭 | `browser_login_needed` 를 `message` 41자(줄바꿈 포함)로 부르고 넘기기 목록 API 를 읽는다 | 응답 `guide` 가 40자(39자와 "…"), 줄바꿈이 빈칸, 카드 제목과 알림 글은 그대로 | 격리된 API, H2 테스트(`ConnectorHandoffEndpointTest`, `BrowserLoginRequesterTest`) | worker | 없음 | PR 전 |
| REQ7 | 다른 실행이 같은 사이트의 열린 카드를 다시 쓴다 | 글 없이 다시 알린다 | 앞 글이 지워진다 | 단위 테스트(`BrowserLoginRequesterTest`) | worker | 없음 | PR 전 |
| REQ7 | 탭 주소가 IP 인 화면 | 화면 사건 `tabs` 를 만든다 | 그 항목 `site` 가 null, 도메인 주소는 등록 도메인 | 단위 테스트(`BrowserScreenTabsTest`) | worker | 없음 | PR 전 |
| REQ7 | Control Plane 넘기기, 브라우저 꺼짐 | 넘기기 목록 API | `siteName` null, 응답은 성공 | 단위 테스트(`HandoffViewSitesTest`) | worker | 없음 | PR 전 |
| REQ7 | 배포된 서버, 평가 전용 사용자 | 품질 묶음 `in-chat-login` 을 돌린다 | 새 문항 통과 | 운영 품질 화면 | 코디네이터 | 배포(3번) | PR 뒤 |
