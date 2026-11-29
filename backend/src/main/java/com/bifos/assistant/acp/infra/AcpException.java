package com.bifos.assistant.acp.infra;

import lombok.Getter;

/** ACP 호출이 실패했다. 런타임이 JSON-RPC 오류로 답했으면 그 코드를 갖고, 연결이 끊겼거나 답이 없었으면 코드가 없다. */
@Getter
public class AcpException extends RuntimeException {

    /** ACP 가 「로그인이 필요하다」 에 쓰는 JSON-RPC 오류 코드다. */
    static final int AUTH_REQUIRED = -32000;

    private final Integer code;


    AcpException(Integer code, String message) {
        super(message);
        this.code = code;
    }


    AcpException(String message, Throwable cause) {
        super(message, cause);
        this.code = null;
    }
}
