package com.bifos.assistant.connector.connection.domain;

/**
 * 연결 방식과 다시 연결 필요 상태다. 제공자 이름이 비면 직접 입력한 연결이다.
 *
 * <p>직접 입력한 연결의 다시 연결 필요는 값을 암호문 칸으로 옮기지 못한 옛 연결에만 남아 있다. 다시 등록하면 지워진다.
 */
public record ConnectionAuth(String provider, boolean reconnectRequired) {
    public static final ConnectionAuth MANUAL = new ConnectionAuth(null, false);

    /** 옮기지 못한 직접 입력 연결이다. */
    public static final ConnectionAuth MANUAL_RECONNECT = new ConnectionAuth(null, true);


    public ConnectionAuth {
        if (provider != null && provider.isBlank()) {
            throw new IllegalArgumentException("invalid connector authentication");
        }
    }


    public boolean usesOAuth() {
        return provider != null;
    }
}
