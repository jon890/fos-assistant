package com.bifos.assistant.browser.login.domain.type;

/** 로그인 화면의 단계다. 판정 식의 조건은 docs/features/browser/in-chat-login/design.md 의 「PR1 로그인 화면 판정」 표, 판단의 단계 대응은 「PR8 판단 호출」 표가 갖는다. */
public enum LoginStep {
    /** 비밀번호 칸 하나와 아이디 칸이 없거나 하나다. */
    CREDENTIALS,
    /** 비밀번호 칸 없이 아이디 칸 하나다. 아이디를 먼저 받는 화면이다. */
    USERNAME,
    /** 로그인 호스트에서 인증번호 칸 하나다. */
    CODE,
    /** 우리가 제출한 뒤 같은 호스트에 로그인 칸이 다시 보이고 틀렸다는 근거가 있다. */
    WRONG,
    /** 로그인 칸과 인증번호 칸이 없고 로그인 호스트 밖이다. */
    DONE,
    /** 우리가 제출한 뒤 새 문서가 로그인 호스트에 머물고 로그인 칸이 없다. 사람에게 마쳤는지 묻는다. */
    SETTLED,
    /** 그 밖의 화면이다. 원격 화면으로 넘긴다. */
    UNKNOWN,
    /** 로그인 판단이 아직 돌고 있다. 웹이 1초마다 다시 읽는다(설계 「PR8 판단 호출」). */
    JUDGING,
    /** 판단이 로그인 화면이 아니라고 본 화면이다. 카드는 뜬 채 원격 화면을 크게 권한다(설계 「PR8 단계와 카드」). */
    NOT_LOGIN
}
