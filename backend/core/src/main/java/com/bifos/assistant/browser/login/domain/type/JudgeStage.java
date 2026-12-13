package com.bifos.assistant.browser.login.domain.type;

/**
 * 로그인 판단이 고른 화면의 단계다. 카드 모양과 서버가 누를 수 있는 단추가 단계에 묶인 안전 판정이라 코드에 둔다(docs/features/browser/in-chat-login/
 * design.md 의 「PR8 판단 호출」 의 단계 표). 판단 답의 글은 소문자 이름이다.
 */
public enum JudgeStage {
    /** 아이디나 비밀번호 칸, 간편 로그인 단추가 있는 로그인 화면이다. */
    CREDENTIALS,
    /** 2단계 인증 번호 칸이나 그 요청 단추가 있는 화면이다. */
    CODE,
    /** 휴대폰이나 앱 승인을 기다리는 화면이다. */
    APPROVAL,
    /** 아이디나 비밀번호가 틀렸다는 화면이다. */
    WRONG,
    /** 제공자의 정보 제공 동의 화면이다. */
    CONSENT,
    /** 제공자의 계정 고르기 화면이다. */
    ACCOUNT,
    /** 로그인을 마친 화면이다. */
    DONE,
    /** 보안 질문에 답하는 화면이다(설계 「PR8b 카드가 받는 단계 넓히기」). */
    QUESTION,
    /** 그림 글자 보안문자의 글자를 넣는 화면이다. 그림은 모델에 보내지 않는다(설계 DECISION52). */
    CAPTCHA,
    /** 끌어 맞추는 퍼즐처럼 카드로 할 수 없는 화면이다. */
    HUMAN,
    /**
     * 값을 넣고 제출한 뒤 사이트가 오류 창이나 오류 글로 로그인을 받지 않은 화면이다. 제출 뒤 물음({@code after_submit})에만 쓴다(설계 「PR11 사이트 거부의
     * 판단」). {@code error} 칸이 그 오류 글의 번호다.
     */
    REJECTED,
    /**
     * 로그인을 마친 뒤 "로그인 상태를 유지할까요?", "이 기기를 기억할까요?" 처럼 유지 여부만 묻는 화면이다. 카드 단계가 아니고 서버가 유지 단추를 누른 뒤 다시
     * 판단한다(docs/features/browser/login-keep/design.md 의 「판단 결과」). {@code keep} 칸이 유지 단추다.
     */
    KEEP_ASK
}
