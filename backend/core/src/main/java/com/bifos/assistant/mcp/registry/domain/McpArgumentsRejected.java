package com.bifos.assistant.mcp.registry.domain;

import com.bifos.assistant.shared.util.ToolFailureText;

/**
 * 도구 인자를 받지 않는다는 뜻이다. 인자 record 의 생성자나 도구 메서드가 던지면 모델은 고칠 방법이 든 인자 오류 결과를 받는다.
 */
public class McpArgumentsRejected extends RuntimeException {
    /** 거절 사유를 따로 정하지 않은 인자 오류의 글이다. */
    public static final ToolFailureText MALFORMED = ToolFailureText.alternative(
        "인자 형식이 올바르지 않습니다.", "도구 설명의 인자 형식에 맞게 고쳐 다시 부른다");
    /** 거절 사유를 따로 정하지 않은 인자 오류의 사유 코드다. */
    public static final String MALFORMED_REASON = "invalid_arguments";

    private final ToolFailureText guide;
    private final String reason;


    public McpArgumentsRejected() {
        this(MALFORMED, MALFORMED_REASON);
    }


    /**
     * @param guide 모델이 받는 까닭과 다음 방법
     * @param reason 서버 로그와 결과의 {@code reason} 칸에 남는 영문 사유 코드. 인자 값을 넣지 않는다
     */
    public McpArgumentsRejected(ToolFailureText guide, String reason) {
        super(reason);
        this.guide = guide;
        this.reason = reason;
    }


    public ToolFailureText guide() {
        return guide;
    }


    public String reason() {
        return reason;
    }
}
