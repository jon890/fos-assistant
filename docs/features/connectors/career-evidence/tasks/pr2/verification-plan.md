# 커리어 근거 PR2 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ8 | 테스트가 만든 PDF, DOCX, MD, TXT 와 `.docx` 이름의 일반 ZIP | `cd backend && ./gradlew test --tests '*AttachmentDocumentsTest' --tests '*DocumentAttachmentTest'` | 네 형식은 저장되고 일반 ZIP, NUL 이 든 TXT, 머리가 틀린 PDF 는 행과 파일 없이 거절된다 | 로컬 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 다른 사용자의 대화와 상한까지 올린 첨부 | 같은 통합 테스트의 남의 대화, 장수 상한 사례 | 남의 대화는 거절되고 사진과 문서가 한 상한으로 세진다 | 로컬 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 사진 한 장과 문서 한 개를 보낸 대화 | 실행 입력을 만드는 통합 테스트 | 문서 구역에 경로와 형식이 있고 사진 순번은 1이다 | 로컬 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 셸 도구가 꺼진 에이전트와 켜진 에이전트 | `cd web && pnpm exec playwright test --config test/browser/playwright.config.ts chat-document-attachment` | 셸 없는 에이전트는 문서 고르기가 막히고 안내가 보이며, 보낸 문서는 칩으로만 보인다 | 로컬 Playwright | worker | 없음 | PR 전 |
| REQ1 | 8,000자 사용자 메시지, 요청자 소유 비공개 에이전트, 그룹 공개 에이전트, 다른 사용자의 에이전트 | `cd backend && ./gradlew test --tests '*McpDelegateUserMessageTest'` | 원문이 바이트 그대로 "보낸 글.txt" 로 저장되고 경로가 맡은 실행 입력에 적힌다. 권한 밖 대상은 첨부와 실행이 생기지 않는다 | 로컬 H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ8 | 평가 사용자에 커리어 플러그인을 붙인 에이전트 | `scripts/dev/run-eval.ts --bundle career-evidence` 나 관리자 "품질" 화면 | 붙여 넣은 글 원문 전달 문항이 통과한다 | 운영 배포본 | 코디네이터 | 배포 | PR 뒤 |
| REQ8 | 실제 계정의 기본 대화 | PDF 하나를 올려 커리어 에이전트에 근거로 맡긴다 | 문서 칩이 보이고 근거 목록에 그 파일이 생긴다 | 운영 배포본 | 코디네이터 | 배포 | PR 뒤 |
