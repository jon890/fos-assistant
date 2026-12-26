package com.bifos.assistant.mcp.tool.followup.application.dto;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * 이 실행이 끝내기에서 할 수 있는 일이다.
 *
 * @param only 이 할 일들에만 한다. 공개 식별자다. null 이면 요청자의 모든 할 일이다
 */
public record FollowUpRight(Run run, @Nullable Set<String> only) {
    public static final FollowUpRight NOTHING = new FollowUpRight(Run.NONE, null);


    /** 끝내기 도구가 실행마다 하는 일이다. */
    public enum Run {
        /** 바로 끝낸다. */
        DIRECT,
        /** 할 일을 바꾸지 않고 확인 카드를 만든다. 비서가 시작한 일이면 카드 없이 끝낸다. */
        CONFIRM,
        /** 바꾸지 않는다. */
        NONE
    }
}
