package com.bifos.assistant.mcp.registry.domain;

import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.regex.Pattern;

/**
 * 도구 인자를 받지 않는다는 뜻이다. 인자 record 의 생성자나 도구 메서드가 던지면 모델은 고칠 방법이 든 인자 오류 결과를 받는다.
 */
public class McpArgumentsRejected extends RuntimeException {
    private static final Pattern SAFE_FIELD_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");

    /** 거절 사유를 따로 정하지 않은 인자 오류의 글이다. */
    public static final ToolFailureText MALFORMED = malformed("");
    /** 거절 사유를 따로 정하지 않은 인자 오류의 사유 코드다. */
    public static final String MALFORMED_REASON = "invalid_arguments";

    private final ToolFailureText guide;
    private final String reason;


    public McpArgumentsRejected() {
        this(MALFORMED, MALFORMED_REASON);
    }


    /** @param detail 입력값 없이 인자를 고칠 자리와 까닭만 담은 한 줄 */
    public McpArgumentsRejected(String detail) {
        this(malformed(detail), MALFORMED_REASON);
    }


    private static ToolFailureText malformed(String detail) {
        String message = "인자 형식이 올바르지 않습니다.";
        if (!detail.isEmpty()) {
            message += "\n" + detail;
        }
        return ToolFailureText.alternative(message, "도구 설명의 인자 형식에 맞게 고쳐 다시 부른다");
    }


    public static McpArgumentsRejected unknownField(String location, String name) {
        String safeName = canShowFieldName(name) ? name : "이름을 알 수 없는 칸";
        String object = location.isEmpty() ? "인자에" : location + " 에";
        return new McpArgumentsRejected(object + " 없는 칸입니다. " + safeName);
    }


    public static boolean canShowFieldName(String name) {
        return SAFE_FIELD_NAME.matcher(name).matches();
    }


    public static McpArgumentsRejected missingField(String location) {
        return new McpArgumentsRejected("빠진 칸입니다. " + location);
    }


    public static McpArgumentsRejected invalidField(String location, String problem) {
        return new McpArgumentsRejected((location.isEmpty() ? "인자는" : location + " 칸은") + " " + problem);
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
