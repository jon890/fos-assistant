`GET /api/v1/browser/screen` 과 `POST /api/v1/browser/screen/input` 이 화면을 넘긴 카드의 번호 `handoffId` 를 받는다. 주면 그 카드가 가리키는 브라우저만 열고 입력한다. 남의 카드, 닫힌 카드, 다른 카드로 연 화면은 `BROWSER_SCREEN_CLOSED` 다.
