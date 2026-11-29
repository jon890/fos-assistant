package com.bifos.assistant.shared.net;

/**
 * 공개 주소 읽기가 응답을 받지 못했다. 로그와 응답에 경로와 질의 문자열은 담지 않는다. 사용자가 보낸 주소의 질의에 개인 값이 있을 수 있다.
 *
 * <p>{@link #refused()} 는 검사에 걸려 연결하지 않은 것이고, 아니면 연결이나 넘겨주기를 따라가다 실패한 것이다.
 */
public final class PublicUrlRejectedException extends RuntimeException {

    private final String reason;
    private final String host;
    private final boolean refused;


    private PublicUrlRejectedException(String reason, String host, boolean refused, Throwable cause) {
        super("public url " + reason, cause);
        this.reason = reason;
        this.host = host;
        this.refused = refused;
    }


    static PublicUrlRejectedException refused(String reason, String host) {
        return new PublicUrlRejectedException(reason, host, true, null);
    }


    static PublicUrlRejectedException failed(String reason, String host, Throwable cause) {
        return new PublicUrlRejectedException(reason, host, false, cause);
    }


    /** 고정 코드다. 검사에 걸린 까닭이나 {@code connect}, {@code bad_location}, {@code too_many_redirects} 다. */
    public String reason() {
        return reason;
    }


    public String host() {
        return host;
    }


    public boolean refused() {
        return refused;
    }
}
