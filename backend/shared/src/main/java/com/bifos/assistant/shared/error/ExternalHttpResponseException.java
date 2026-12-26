package com.bifos.assistant.shared.error;

/** 외부 웹 서버가 요청을 마치지 못하게 하는 HTTP 응답을 돌려줬다. */
public final class ExternalHttpResponseException extends RuntimeException {

    private final int status;


    public ExternalHttpResponseException(int status) {
        super("external HTTP status " + status);
        this.status = status;
    }


    public int status() {
        return status;
    }
}
