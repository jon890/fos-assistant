package com.bifos.assistant.chat.conversation.domain.type;

/** 사용자 메시지로 보낸 글을 누가 만들었는가다. 표시일 뿐이고 이 값으로 권한을 넓히지 않는다. 단추가 만든 글이면 앞 실행을 확인해 바깥 서비스 쓰기를 좁힌다. */
public enum TextSource {

    /** 사용자가 직접 썼거나 질문 카드에서 고른 답이다. */
    PERSON,

    /** 카드 단추가 만든 이어 가기 글이다. 지금은 새로 만들지 않고 이미 저장한 글에만 있다. 화면이 말풍선을 그리지 않는다. */
    CARD,

    /** 제안의 「시작하기」 나 승인 카드의 「다시 시도」 같은 단추가 대신 넣은 글이다. 화면은 다른 글처럼 말풍선을 그린다. */
    BUTTON;


    /** 저장한 줄의 두 표시로 정한다. 없는 표시는 거짓이다. */
    public static TextSource of(Boolean card, Boolean button) {
        if (Boolean.TRUE.equals(card)) {
            return CARD;
        }
        return Boolean.TRUE.equals(button) ? BUTTON : PERSON;
    }


    /** 저장하는 {@code card} 표시다. 아니면 칸을 쓰지 않게 null 이다. */
    public Boolean card() {
        return this == CARD ? true : null;
    }


    /** 저장하는 {@code button} 표시다. 아니면 칸을 쓰지 않게 null 이다. */
    public Boolean button() {
        return this == BUTTON ? true : null;
    }
}
