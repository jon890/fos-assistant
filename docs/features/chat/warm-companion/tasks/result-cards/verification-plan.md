# 정리된 결과 카드 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ7 | 가짜 Hermes 의 `RESULT_RECEIPT_PROBE` 답(결론 한 문장과 결제 3건 블록) | `web/test/browser/result-card.spec.ts` 의 영수증 테스트를 360px 에서 돌린다 | 결론 문장이 보이고 그 아래 영수증 카드에 항목 3개, 합계 "47,800원", "합계" 줄, 차이 알약이 보인다. 태그 원문이 보이지 않는다 | 로컬 Playwright, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ7 | 가짜 Hermes 의 `RESULT_LINES_PROBE` 답(아침 브리핑 모양) | 같은 spec 의 줄 목록 테스트 | 줄 목록 카드에 이모지 동그라미, 이름, 한 문장이 3줄 보이고 값 칸과 큰 합계가 없다 | 로컬 Playwright, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ7 | Control Plane 테스트 환경 | `ResultBlockInstructionsTest`, `BriefingRunTest` 를 돌린다 | 모든 범위의 공통 지시에 답변 형식 다음 결과 블록 절이 같은 글로 들고, 답변 형식 절에 표 대신 결과 블록을 쓰는 예외가 있고, 브리핑 지시에 결과 블록 줄이 있다 | 로컬 Gradle(H2) | worker | 없음 | PR 전 |
| REQ7 | 배포된 Control Plane 과 실제 모델 | 관리자 품질 화면이나 `scripts/dev/run-eval.ts --bundle warm-companion` 으로 묶음을 평가 전용 사용자로 돌린다 | 결제 내역 문항의 답에 `<result` 가 있고, 여행 비용 문항의 답에 "근거" 가 있고 `<result` 가 없다 | 운영 Control Plane 의 평가 전용 사용자 | 코디네이터 | 배포 | PR 뒤 |
| REQ7 | 배포 뒤 사람 계정의 아침 브리핑 | 코디네이터가 브리핑을 한 번 왕복해 기본 대화를 연다 | 브리핑 답이 인사 한 줄과 줄 목록 카드로 보인다. 정한 시각에 도는 일이라 묶음 문항으로 돌릴 수 없어 사람 계정으로 본다 | 운영 웹 | 코디네이터 | 배포 | PR 뒤 |
| REQ8 | 결과 블록 파서 단위 테스트 | `web/test/unit/result-block.test.ts`, `web/test/unit/answer-blocks.test.ts` 를 돌린다 | 값 있는 항목 5개 이하는 영수증, 6개 이상은 접힌 내역, 값이 없으면 줄 목록이다. 값 섞임은 값 있는 항목 수로 고른다. 닫히지 않은 블록과 어긋난 블록은 원문 코드 블록, 숫자 칸 상한 초과는 코드 블록, 글 칸 초과는 잘림이다 | 로컬 Node | worker | 없음 | PR 전 |
| REQ8 | 가짜 Hermes 의 `RESULT_FOLDED_PROBE` 답(값 있는 항목 7개) | `result-card.spec.ts` 의 접힌 카드 테스트 | 결론 금액과 "내역 7건" 단추가 보이고 항목은 숨어 있다. 누르면 7개가 펼쳐진다. 단추 높이 44px 이상 | 로컬 Playwright, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ8 | 표가 든 가짜 Hermes 답 | `web/test/browser/chat.spec.ts` 의 표 테스트 | 표 감싸개가 카드 면 바탕과 둥근 모서리를 갖고, 문장 칸은 줄바꿈하고 열이 많은 표만 카드 안에서 가로로 넘긴다 | 로컬 Playwright, 가짜 Hermes | worker | 없음 | PR 전 |
| REQ7, REQ8 | 세 결과 카드 | `result-card.spec.ts` 의 대비와 스크린샷 테스트를 360px 과 1280px, 라이트와 다크에서 돌린다 | 차이 알약, 설명, 제목 글자가 그린 바탕과 4.5:1 이상이다. `warm-result-*.png` 가 남는다 | 로컬 Playwright, 가짜 Hermes | worker | 없음 | PR 전 |
