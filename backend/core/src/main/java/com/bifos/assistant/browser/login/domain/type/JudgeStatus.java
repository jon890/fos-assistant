package com.bifos.assistant.browser.login.domain.type;

/**
 * 로그인 판단이 서버에 넘기는 상태다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 서버는 다음 칸을 이 값으로만 고른다. 승인, 캡차,
 * 카카오 같은 세부 종류는 상태를 늘리지 않고 판단의 방식({@code method})과 안내 한 줄({@code message})에 둔다. 판단의 단계({@link JudgeStage})는 카드에 보일
 * 칸과 단추를 고르는 데만 쓴다.
 */
public enum JudgeStatus {
    /** 화면이 아직 넘어가는 중이다. 서버는 1초 뒤 다시 본다. */
    MOVING,
    /** 로그인을 마쳤다. 서버는 받은 값의 저장을 확정하고 기억한 작업 주소로 돌아간다. */
    DONE,
    /** 아이디, 비밀번호, 인증번호처럼 값을 받아 넣을 화면이다. */
    NEEDS_VALUES,
    /** 넣은 값이 틀렸거나 사이트가 받지 않았다. 값 받기 카드로 돌아가고 저장값은 바꾸지 않는다. */
    WRONG_VALUES,
    /** 휴대폰 승인처럼 사람이 할 일이 남았다. 카드는 판단의 안내 한 줄과 원격 화면을 보인다. */
    HUMAN,
    /** 아직 아무것도 넣지 않았는데 로그인 화면이 아니다. 비서가 잘못 알린 화면이다. */
    NOT_LOGIN
}
