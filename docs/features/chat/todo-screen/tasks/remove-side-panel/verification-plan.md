# 옆 패널 없애기 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ6 | 기본 대화, 승인 줄 하나 | `cd web && pnpm test:browser shell.spec.ts assistant-presence.spec.ts approval-card.spec.ts room-follow-ups.spec.ts` (데스크톱 1280px project, 휴대폰은 `setViewportSize` 로 360px) | 위 막대와 머리 줄에 "할 일" 단추가 없고 `todo-panel` 이 어떤 진입으로도 없다. 위 막대 한 줄을 누르면 흐름 카드로 간다. `?todo=open` 으로 들어오면 흐름의 맨 위 카드로 가고 주소에서 값이 지워진다 | 로컬 브라우저 테스트(빌드한 웹, H2 Control Plane, 가짜 Hermes) | worker | 없음(phase 02 뒤) | PR 전 |
| REQ6 | 작업 과정 패널과 결과물 패널을 여는 대화 | `cd web && pnpm test:browser task-card.spec.ts stop.spec.ts artifact.spec.ts activity-panel.spec.ts` | 작업 과정 보기와 결과물 줄이 지금처럼 옆 자리에 열린다 | 로컬 브라우저 테스트 | worker | 없음(phase 02 뒤) | PR 전 |
| REQ7 | 넘기기 카드 둘, 결제 넘기기, 맡긴 일 카드 안 넘기기 | `cd web && pnpm test:browser handoff-card.spec.ts` (1280px, 360px, 1023px 과 1024px 경계) | 1024px 이상은 카드 자리, 미만은 전체 화면과 탭 바 숨김. 하나만 펼침, 새 답에도 펼친 채, 다른 곳에 갔다 오면 접힘, 단추와 주소 바뀜 묻기, 닫기 뒤 카드 남음, 넘기기 닫기면 화면도 닫힘, 전체 화면 Esc 가 답을 멈추지 않고 화면만 접음 | 로컬 브라우저 테스트 | worker | 없음(phase 01 뒤) | PR 전 |
| REQ8 | 기본 대화의 열린 넘기기, 보관함 대화의 넘기기 | `cd web && pnpm test:browser handoff-card.spec.ts room-follow-ups.spec.ts` 와 `cd web && pnpm test:node` 의 `notification.test.ts` | `?handoff=<기본 대화>` 와 `?handoff=open` 이 가장 최근 넘기기 카드로 스크롤하고 화면을 펼친다. 보관함 대화 알림은 대화 맨 아래 다른 대화 줄로 간다. 열 넘기기가 없으면 대화만 연다 | 로컬 브라우저 테스트와 node 테스트 | worker | 없음(phase 01 뒤) | PR 전 |
