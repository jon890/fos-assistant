package com.bifos.assistant.mcp.tool.file.application.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 파일을 본인에게 보낸 결과나 보내지 못한 까닭이다.
 *
 * @param repeated 되풀이한 호출이라 이번에 새로 보내지 않고 앞선 결과를 주었는가
 * @param name 보낸 파일의 이름. {@code SENT} 에 있고, {@code UNKNOWN} 에는 없을 수 있다
 * @param address 보낸 주소. {@code SENT} 에 있고, {@code UNKNOWN} 에는 없을 수 있다
 * @param connections 고를 연결. {@code CHOOSE_CONNECTION} 에만 있다
 */
public record SelfFileMailOutcome(Status status, boolean repeated, @Nullable String name, @Nullable String address, List<Connection> connections) {

    public static SelfFileMailOutcome of(Status status) {
        return new SelfFileMailOutcome(status, false, null, null, List.of());
    }


    /** 파일을 보낼 수 있는 요청자의 연결이다. */
    public record Connection(String id, String label) {
    }

    /** 도구 결과에 이름 그대로 나간다. */
    public enum Status {
        SENT,
        /** 보냈는지 모른다. 다시 보내지 않는다. */
        UNKNOWN,
        /** 지웠거나 없거나 요청자의 것이 아니다. */
        NOT_FOUND,
        /** 파일 여러 개로 된 묶음이거나 메일 서비스가 받지 않는 파일이다. */
        REFUSED,
        TOO_LARGE,
        /** 파일을 보낼 수 있는 연결이 없다. */
        NOT_CONNECTED,
        CHOOSE_CONNECTION,
        /** 연결한 계정이 거절했거나 보내는 사이에 바뀌었다. */
        RECONNECT,
        UNAVAILABLE
    }
}
