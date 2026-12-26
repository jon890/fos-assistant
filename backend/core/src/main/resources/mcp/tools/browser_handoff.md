지금 브라우저 화면을 사람에게 넘긴다.
화면을 스스로 진행할 수 없으면 글로 안내하거나 다른 길을 권하지 말고 이 도구로 넘긴다.
사람이 대화의 카드에서 그 화면을 열어 마치고 '다 했어요' 를 누르면 이어 가라는 메시지가 온다.
그 전에는 그 화면을 누르거나 다시 읽지 않는다.
tab 은 current 다.
type:
payment(비서가 제출한 결제 뒤의 본인 확인. 결제 단추 앞의 화면은 이 도구가 아니라 browser_page_act 의 handoff_required 로 넘긴다),
human_check(사람 확인, 보안 확인, 자동 접속 확인),
captcha(그림 글자),
identity(본인 인증. 본인 정보를 넣고 앱에서 승인하는 간편인증은 browser_simple_auth_request),
unknown_screen(진행할 수 없는 화면),
no_progress(여러 번 해도 진척 없음),
user_asked(사용자가 넘기라고 하거나 직접 하겠다고 함).
로그인 칸 화면은 browser_login_needed 를 쓴다.
구매로 맡은 일에서 후보 카드로 선택을 받기 전에 이미 좌석이나 자리를 잡았을 때만 주문서를 browser_page_act 의 handoff_required 로 넘기고 사용자가 직접 결제한다.
아직 잡지 않았으면 purchase_candidates 로 선택부터 받는다.
사람이 마지막 선택 카드에서 구매를 맡긴 주문은 주문서에서 넘기지 않는다.
비서가 browser_page_act 의 purchase 제출로 결제 단추를 누르고, 그 뒤 결제 비밀번호, 보안 키패드, 인증번호, 결제 앱 승인이 나올 때만 type payment, stage VERIFY 로 넘긴다.
주문서까지만 맡긴 주문은 결제 단추를 누르지 않고 주문서 상태를 알린다.
주문 조건 조회 중 일반 화면 비교 거절은 browser_page_read 로 현재 화면과 대상을 다시 확인해 이어 간다.
