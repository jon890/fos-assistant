package com.bifos.assistant.browser.login.domain.type;

/**
 * 저장한 로그인 줄을 펼쳤을 때 보일 안전 줄의 종류와 글이다. 차례는 화면에 보이는 차례다. 글마다의 근거는
 * docs/features/connectors/connection-guide/design.md 의 「공통 줄」 표가 갖는다.
 */
public enum SavedLoginSafety {
    /** 로그인 줄 가운데 아이디와 비밀번호가 저장된 줄. */
    CREDENTIALS_SEALED("아이디와 비밀번호는 암호화해 보관하고, 비서에게는 그 값을 보여 주지도 건네지도 않아요"),
    /** 모든 로그인 줄. 글은 구매의 신규 접수 전환 여부로 고른다({@link #text(boolean)}). */
    PAYMENT("구매는 비서가 주문서까지 준비하고 그 탭을 넘겨 직접 결제해요. 결제, 송금, 충전, 증권 주문 단추는 비서가 누르지 않고 탭을 넘겨 직접 눌러요"),
    /** 모든 로그인 줄. */
    COOKIES_IN_PROFILE("로그인 상태는 나만 쓰는 브라우저에 남아요"),
    /** 간편 로그인 계정 역할의 로그인 줄. */
    PROVIDER_PERSON_STEPS("간편 로그인 중 휴대폰 승인, 인증번호, 보안문자, 정보 제공 동의가 나오면 직접 해요"),
    /** 간편인증 줄. */
    IDENTITY_SEALED("본인 정보는 암호화해 보관하고, 주민등록번호 뒷자리와 생년월일은 다시 보여 주지 않아요"),
    /** 간편인증 줄. */
    IDENTITY_THIS_SITE("저장한 본인 정보는 이 사이트의 간편인증에만 써요"),
    /** 간편인증 줄. */
    AUTH_APP_BY_PERSON("인증 앱에서 승인하는 일은 직접 해요");


    /** 구매의 신규 접수가 마지막 선택으로 바뀐 뒤의 결제 줄이다. */
    static final String PAYMENT_LAST_CHOICE = "마지막 선택에서 구매를 맡긴 주문만 비서가 결제 단추까지 눌러요. 결제 비밀번호, 보안 키패드, 결제 앱 승인은 탭을 넘겨 직접 해요";

    private final String text;


    SavedLoginSafety(String text) {
        this.text = text;
    }


    /**
     * 보일 글이다.
     *
     * @param lastChoice 구매의 신규 접수가 마지막 선택으로 바뀌었는가. {@link #PAYMENT} 만 이 값을 본다
     */
    public String text(boolean lastChoice) {
        return this == PAYMENT && lastChoice ? PAYMENT_LAST_CHOICE : text;
    }
}
