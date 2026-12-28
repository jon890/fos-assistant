package com.bifos.assistant.shared.cache;

/** DB 의 값을 메모리에 둔 캐시 하나다. {@link RefreshableCaches} 에 이름으로 등록해 관리자가 다시 읽게 한다. */
public interface Refreshable {

    /** 관리자에게 보이는 이름이다. 담은 값이나 열쇠를 넣지 않는다. */
    String name();


    /** 지금 담은 수다. */
    int size();


    /** DB 의 지금 값을 다시 읽게 한다. 다시 읽지 못해 옛 값을 계속 쓰면 예외를 던진다. */
    void refresh();
}
