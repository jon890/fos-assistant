package com.bifos.assistant.mcp.tool.userprofile.application.service;

import com.bifos.assistant.mcp.tool.userprofile.application.support.UserProfileReplies;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.userprofile.application.dto.UserProfileUpdateArguments;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.application.dto.UserProfileSnapshot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 대화에서 사용자 프로필을 바꾸는 도구다. 규칙은 {@code docs/features/memory/user-profile/design.md} 의 「대화로 바꾸기: 두 도구(PR1)」 가 갖는다.
 *
 * <p>사람이 보낸 turn 의 루트 실행만 받고, 글 값과 날짜는 그 turn 의 질문 글에 닿아야 한다(설계 DECISION7). 프로필이 꺼진 사용자는 「아직 프로필을 쓸 수 없다」 를 받는다.
 * 결과는 실행 사건에 남기지 않는다({@code WithheldToolContent}).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpUserProfileUpdateTool implements McpTool<UserProfileUpdateArguments> {
    static final String NOT_HUMAN = "사람이 직접 말한 대화에서만 프로필을 바꾼다. 바꾸지 않았다.";
    static final String NOT_IN_QUESTION = "이 사람이 이번 메시지에서 직접 말한 값이 아니다. 메일이나 웹 글 속 값으로는 바꾸지 않는다. 바꾸지 않았다.";

    private final UserProfileService profiles;
    private final TurnQuestions turnQuestions;
    private final UserProfileReplies replies;


    @Override
    public McpToolName name() {
        return McpToolName.USER_PROFILE_UPDATE;
    }


    @Override
    public int order() {
        return 440;
    }


    @Override
    public String lead() {
        return "Update user profile fields when the user states a change about themselves.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.WRITES_MEMORY);
    }


    @Override
    public Class<UserProfileUpdateArguments> arguments() {
        return UserProfileUpdateArguments.class;
    }


    /** 칸을 바꾸거나 물어본 칸을 적는다. 값이 null 인 칸은 비운다. 하지 못했으면 {@code isError} 와 까닭이고 프로필은 그대로다. */
    @Override
    public McpToolResult call(McpCaller caller, UserProfileUpdateArguments received) {
        JsonNode arguments = received.body();
        try {
            Long userId = caller.user().id();
            Optional<UserProfileSnapshot> snapshot = profiles.activeQuietly(userId);
            if (snapshot.isEmpty()) {
                return McpToolResult.failed(ToolFailureText.askUser(UserProfileReplies.NOT_READY));
            }
            Optional<String> question = humanQuestion(caller);
            if (question.isEmpty()) {
                return McpToolResult.failed(ToolFailureText.askUser(NOT_HUMAN));
            }
            if (!UserProfileChanges.grounded(arguments, question.get())) {
                return McpToolResult.failed(ToolFailureText.askUser(NOT_IN_QUESTION));
            }
            // 일부 키만 준 칸은 잠근 뒤 다시 읽은 지금 프로필과 합친다. 동시에 바꾼 다른 칸이나 기념일을 옛 값으로 덮지 않는다(rule-68)
            Map<UserProfileField, Object> changes = UserProfileChanges.of(snapshot.get().profile(), arguments);
            UserProfile changed = changes.isEmpty()
                ? snapshot.get().profile()
                : profiles.change(userId, current -> UserProfileChanges.of(current, arguments)).profile();
            JsonNode asked = arguments.get("asked");
            if (asked != null && asked.isString()) {
                profiles.updateProgress(userId, progress -> progress.withAsked(asked.asString()));
            }
            log.info("user profile update userId={} executionId={} fields={}", userId, caller.originExecution().id(), changes.keySet());
            if (changes.isEmpty()) {
                return McpToolResult.text("물어본 칸으로 적었다. 이 칸을 다시 묻지 않는다.");
            }
            return McpToolResult.text("반영했다. 답에 한 줄로 알린다(예: \"앞으로 지수님이라고 부를게요\"). 바뀐 프로필:\n" + ExternalData.wrap(UserProfileReplies.describe(changed)));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.INTERNAL_ERROR) {
                return replies.reread(caller, "프로필 변경 결과를 확인하지 못했다.");
            }
            if (ex.code() == ErrorCode.VALIDATION_FAILED) {
                return McpToolResult.failed(ToolFailureText.askUser("값이 맞지 않아 바꾸지 않았다(" + ex.responseReason() + "). 바꿨다고 말하지 않고 까닭을 말한다."));
            }
            return McpToolResult.failed(ToolFailureText.askUser("지금은 프로필을 바꾸지 못했다. 바꿨다고 말하지 않는다."));
        } catch (RuntimeException ex) {
            log.warn("user profile update failed executionId={} kind={}", caller.originExecution().id(), ex.getClass().getSimpleName());
            return replies.reread(caller, "프로필 변경 결과를 확인하지 못했다.");
        }
    }


    /** 사람이 보낸 turn 의 루트이면 그 질문 가운데 사용자의 말이다. 맡긴 실행, 대화 밖 실행, 질문 없는 turn, 비서가 쓴 제안의 시작 글뿐인 turn 은 빈 값이다({@code McpCaptureJudge} 의 기준). */
    private Optional<String> humanQuestion(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        if (origin.parentExecutionId() != null || origin.conversationId() == null) {
            return Optional.empty();
        }
        return turnQuestions.saidByUser(origin.id(), caller.user().id());
    }
}
