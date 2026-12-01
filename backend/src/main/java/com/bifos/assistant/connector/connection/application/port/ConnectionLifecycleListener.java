package com.bifos.assistant.connector.connection.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;

/**
 * 연결이 준비되거나 해제된 때를 듣는다(ADR-20261130 / plugin-routines).
 *
 * <p>{@code connector} 가 {@code task} 보다 아래층이라 여기 port 를 두고 위층이 구현한다. 둘 다 그 변경이 커밋된 뒤에 불리고, 같은 연결에
 * 여러 번 불려도 결과가 같아야 한다. 값 등록과 「연결 다시 확인」, 단추 연결의 돌아오기가 모두 {@link #ready} 를 부른다.
 *
 * <p>연결 응답을 막지 않도록 구현은 예외를 던지지 않고 실패를 로그로만 남긴다. 놓친 일은 구현의 매일 돌기가 다시 맞춘다.
 */
public interface ConnectionLifecycleListener {

    /** 그 사용자의 그 플러그인 연결이 {@code READY} 다. */
    void ready(CurrentUser user, String connectorId);


    /** 그 사용자의 그 플러그인 연결을 해제했다. */
    void disconnected(CurrentUser user, String connectorId);
}
