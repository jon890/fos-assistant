package com.bifos.assistant.mcp.tool.followup.application;

import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpFailure;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpItem;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpReplyStatus;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.format.DateTimeFormatter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 할 일을 읽는 도구와 끝내는 도구가 함께 쓰는 답이다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class FollowUpReplies {
    static final String UNAVAILABLE = "할 일을 지금 다루지 못했다. 했다고 말하지 않고, 잠시 뒤 다시 부탁하거나 /todo 화면에서 하라고 안내한다.";
    private static final DateTimeFormatter DUE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ServiceTimeProperties serviceTime;


    static void warn(McpCaller caller, RuntimeException ex) {
        log.warn("follow-up tool failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
    }


    McpToolResult unavailable() {
        return failed(FollowUpReplyStatus.UNAVAILABLE, UNAVAILABLE, List.of());
    }


    McpToolResult failed(FollowUpReplyStatus status, String message, List<FollowUpSnapshot> candidates) {
        FollowUpFailure body = new FollowUpFailure(status, message, candidates.stream().map(this::item).toList());
        // 후보의 제목은 모델이 쓴 글일 수 있어 바깥 글로 감싼다
        return candidates.isEmpty() ? McpToolResult.failed(body, nextFor(status)) : McpToolResult.externalFailed(body, nextFor(status));
    }


    /** 할 일 도구의 실패마다 모델이 해 볼 다음 방법이다(docs/features/agent/tool-fallback/design.md 의 「바꾸는 실패 글」). */
    private static ToolFailureText nextFor(FollowUpReplyStatus status) {
        return switch (status) {
            case NOT_FOUND -> ToolFailureText.alternative(status.wire(), "follow_up_list 로 확인해 다시 부르고, 없으면 사용자에게 되묻는다");
            case ALREADY_CLOSED -> ToolFailureText.alternative(status.wire(), "할 일은 그대로 두고 결과만 답한다");
            case UNAVAILABLE -> ToolFailureText.alternative(status.wire(), "다른 방법이 없으니 /todo 화면에서 하라고 안내하고 잠시 뒤 다시 해 달라고 알린다");
            default -> ToolFailureText.askUser(status.wire());
        };
    }


    FollowUpItem item(FollowUpSnapshot row) {
        String dueAt = row.dueAt() == null ? null : DUE.format(row.dueAt().atZone(serviceTime.zone())) + " (" + serviceTime.name() + ")";
        return new FollowUpItem(row.publicId().toString(), row.title(), dueAt, row.waiting(), row.startText());
    }
}
