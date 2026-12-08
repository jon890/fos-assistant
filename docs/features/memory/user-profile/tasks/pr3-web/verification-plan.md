# 사용자 프로필 PR3 인수 검증 계획

서버는 PR1, PR2 가 머지돼 있다. 브라우저 테스트는 실제 Control Plane(H2, 가짜 Hermes)을 쓰고, 기억의 `profileMoving` 과 꺼진 사용자만 목록 응답을 가짜로 준다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 기억이 없는 새 사용자, 접속 API 한 번 | `cd web && pnpm test:browser profile.spec.ts` | "지수", 반말, 짧게, "서울 마포구", 시간대, 생일 3월 2일, "백엔드 개발자" 를 저장하고 다시 열면 그 값이 보인다. 21자 이름은 까닭과 함께 거절된다. 도로명과 번지 칸이 없다 | Playwright, 데스크톱과 모바일 | worker | 없음 | PR 전 |
| REQ7 | 확인 전 칸이 든 프로필 응답(가짜) | 같은 spec 의 확인 사례 | "기억에서 가져온 값, 확인 전" 과 "확인" 이 보이고, `?confirm=name` 으로 열면 그 칸이 강조된다. 확인하면 `confirm` 경로를 부른다 | 같다 | worker | 없음 | PR 전 |
| REQ2 | 기억이 없는 새 사용자 | `cd web && pnpm test:browser onboarding.spec.ts` | 첫 접속에 "어떻게 불러드릴까요?" 창, 호칭 단계 뒤 닫고 새 탭으로 다시 접속하면 다음 단계, 또 닫으면 창 없이 띠, 띠를 누르면 남은 단계, 새로 고침은 접속으로 세지 않음, 모두 건너뛰면 창과 띠가 없다. 대화 대신 프로필 API 로 넣은 호칭이 호칭 단계에 채워져 있다 | 같다 | worker | 없음 | PR 전 |
| REQ2 | 꺼진 사용자(가짜 응답 `active=false`) | 같은 spec 과 profile.spec 의 꺼진 사례 | 창과 띠가 없고, "내 프로필" 은 값과 준비 중 안내만 보이며 저장 단추가 없다 | 같다 | worker | 없음 | PR 전 |
| REQ7 | `profileMoving` 이 든 기억 목록(가짜) | `cd web && pnpm test:browser memory.spec.ts` | 칸 내용뿐인 기억은 "프로필로 옮기는 중, 비서에게 넣지 않음", 다른 내용이 남는 기억은 "호칭은 프로필로 옮기는 중", 나누지 못한 기억은 "프로필로 옮기지 못해" 표시. 표시를 누르면 `/settings/profile?confirm=name` 이다 | 같다 | worker | 없음 | PR 전 |
| REQ1, REQ2 | 기존 화면 | `cd web && pnpm test:browser chat.spec.ts memory.spec.ts briefing-settings.spec.ts` | 공용 fixture 가 온보딩을 꺼 둔 채 기존 테스트가 그대로 통과한다 | 같다 | worker | 없음 | PR 전 |
