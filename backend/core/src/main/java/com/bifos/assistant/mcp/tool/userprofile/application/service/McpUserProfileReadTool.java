package com.bifos.assistant.mcp.tool.userprofile.application.service;

import com.bifos.assistant.mcp.tool.userprofile.application.support.UserProfileReplies;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.application.dto.UserProfileSnapshot;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 요청자의 프로필 다섯 칸을 읽는 도구다. 프로필이 꺼진 사용자는 「아직 프로필을 쓸 수 없다」 를 받는다(docs/features/memory/user-profile/design.md). */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpUserProfileReadTool implements McpTool<NoArguments> {
    private final UserProfileService profiles;
    private final UserProfileReplies replies;


    @Override
    public McpToolName name() {
        return McpToolName.USER_PROFILE_READ;
    }


    @Override
    public int order() {
        return 430;
    }


    @Override
    public String lead() {
        return "Read the user profile fields such as name, tone, place, and birthdays.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<NoArguments> arguments() {
        return NoArguments.class;
    }


    /** 요청자의 다섯 칸 값을 낸다. 생일과 기념일 날짜도 낸다. */
    @Override
    public McpToolResult call(McpCaller caller, NoArguments none) {
        try {
            Optional<UserProfileSnapshot> snapshot = profiles.activeQuietly(caller.user().id());
            if (snapshot.isEmpty()) {
                return McpToolResult.failed(ToolFailureText.askUser(UserProfileReplies.NOT_READY));
            }
            return McpToolResult.text("이 사람의 프로필이다. 확인 전 값도 같게 쓴다.\n" + ExternalData.wrap(UserProfileReplies.describe(snapshot.get().profile())));
        } catch (RuntimeException ex) {
            log.warn("user profile read failed executionId={} kind={}", caller.originExecution().id(), ex.getClass().getSimpleName());
            if (RetryFailure.temporary(ex)) {
                return replies.reread(caller, "프로필을 읽지 못했다.");
            }
            return McpToolResult.failed(ToolFailureText.askUser("지금은 프로필을 읽지 못했다. 모르는 값은 지어내지 않는다."));
        }
    }
}
