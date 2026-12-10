# 넘겨받은 화면 1번 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 기기 인증 넘기기 카드가 있는 대화, 가짜 원격 화면 | `web/test/browser/handoff-card.spec.ts`, `login-card.spec.ts`, `browser-card.spec.ts` 를 데스크톱과 모바일로 돌린다. 화면을 열어 얇은 줄과 도구 줄 요소를 센다. `user-browser-screen.spec.ts` 로 `/browser` 가 지금 꼴인지 본다 | 주소 칸, 뒤로, 새로고침, "새 창으로 열기", "전체 화면" 이 없고 글자 단추가 둘이다. 모바일에만 키보드와 붙여넣기 그림 단추가 있다. 끊긴 뒤 "다시 열기" 가 보인다 | 로컬 웹 빌드와 브라우저 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ2 | 같은 대화, 모바일 폭 | 같은 테스트의 모바일 사례. 화면을 열고 덮개 크기와 탭 바, 원격 `resize` 입력을 본다 | 덮개가 화면 전체이고 탭 바가 숨으며 `resize` 가 그림 칸 크기다. 키보드 높이 규칙은 `web/test/unit/screen-stage-css.test.ts` 가 본다 | 로컬 웹 빌드와 브라우저 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ2 | 실제 아이폰과 사람 계정의 넘기기 하나 | 넘겨받은 화면에서 원격 글자 칸을 누르고 키보드 그림 단추를 눌러 글자를 넣는다 | 얇은 줄이 키보드 위에 남고 원격 화면이 남는 칸에 맞는다 | 운영 배포 뒤 실제 휴대폰 | 코디네이터 | 배포 | PR 뒤 |
| REQ3 | 같은 대화, 데스크톱 폭 | 같은 테스트의 데스크톱 사례 | 화면이 카드 바로 아래 `static` 으로 펼쳐지고 입력창이 함께 보인다 | 로컬 웹 빌드와 브라우저 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ4 | 넘기기 카드와 로그인 카드 | `handoff-card.spec.ts` 와 `login-card.spec.ts`, 단위 테스트 `web/test/unit/handoff-stage.test.ts` | 넘기기 화면의 "다 했어요" 는 닫기 요청 `DONE` 과 정해 둔 글, "그만할래요" 는 `STOP` 만. 로그인 화면의 "그만할래요" 는 닫기 요청 없이 화면만 접고 카드가 남는다 | 로컬 웹 빌드와 브라우저 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ5 | 답이 도는 대화의 넘기기 카드 | `handoff-card.spec.ts` 의 Esc 와 뒤로 가기 사례, `web/test/unit/screen-escape.test.ts` | 화면이 열린 동안 입력창의 Esc 는 화면만 접고 중지가 남는다. 다시 Esc 면 답이 멈춘다. 모바일 뒤로 가기는 화면만 접고, "다 했어요" 뒤 뒤로 가기 한 번이 앞 화면으로 간다. 답장 메뉴가 열려 있으면 Esc 는 메뉴만 닫는다 | 로컬 웹 빌드와 브라우저 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ5 | 큰 사진 보기와 내 파일 고르기 | `my-files`, `chat-attachment.spec.ts`, `generated-image.spec.ts` 의 기존 브라우저 테스트. 개발 서버(`BROWSER_WEB_SERVER=dev`)로 `handoff-card.spec.ts` 모바일 한 번 | 공용 뒤로 가기 훅을 고친 뒤에도 통과하고, 개발 서버의 가짜 해제와 재마운트에서 이력 칸이 빠지지 않는다 | 로컬 웹 빌드와 브라우저 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ6 | 넘긴 화면의 주소가 바뀌는 가짜 화면 사건 | `handoff-card.spec.ts` 의 주소 바뀜 사례와 `handoff-stage.test.ts` | 한 줄이 "화면이 바뀌었어요. 다 마치셨으면 다 했어요를 눌러 주세요" 로 바뀌고 "아직이에요" 가 없다. 딸린 창으로는 바뀌지 않는다. 다시 열면 원래 글이다 | 로컬 웹 빌드와 브라우저 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ8 | 비서가 쓰는 중인 답 안 브라우저 카드 | `web/test/browser/browser-card.spec.ts` | 한 줄 "비서가 쓰는 중이에요: <일 이름>", "닫기" 와 "직접 할게요". 가져간 뒤 "직접 하는 중이에요" 와 "돌려주기", 모바일 그림 단추. 화면 누름은 확인 줄을 묻고 Esc 는 묻지 않고 닫는다. 일 이름 링크로 간 뒤 뒤로 가기가 새 대화를 도로 빼지 않는다 | 로컬 웹 빌드와 브라우저 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ11 | 기기 인증 넘기기와 로그인 카드 | `handoff-stage.test.ts` 의 글 표, `handoff-card.spec.ts`, `login-card.spec.ts` | 넘기기 화면의 한 줄이 "네이버 쇼핑 기기 인증을 해 주세요" 이고 로그인 화면의 한 줄이 카드 제목과 같다 | 로컬 웹 빌드와 브라우저 테스트용 Control Plane | worker | 없음 | PR 전 |
| REQ1 | 실제 휴대폰과 사람 계정의 넘기기 하나 | 붙여넣기 그림 단추로 클립보드 글을 넣고, 두 손가락으로 벌려 크게 본다 | 붙여넣기 권한을 묻거나 붙여 넣을 칸이 열리고, 크게 보기가 지금처럼 된다 | 운영 배포 뒤 실제 휴대폰 | 코디네이터 | 배포 | PR 뒤 |
| REQ5 | 실제 휴대폰과 사람 계정의 넘기기 하나 | 넘겨받은 화면에서 휴대폰의 뒤로 가기를 누른다 | 화면만 접히고 부탁 카드가 남는다 | 운영 배포 뒤 실제 휴대폰 | 코디네이터 | 배포 | PR 뒤 |
