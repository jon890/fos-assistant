package com.bifos.assistant.mcp.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * {@code agent_delegate} 의 {@code with_user_message} 다. 루트 실행이 받은 사용자 메시지를 원문 그대로 TXT 문서 첨부로 저장하고 그 경로를
 * 맡길 지시 앞에 적는다(docs/features/connectors/career-evidence/design.md 의 「근거를 맡기는 길」).
 *
 * <p>대상 에이전트가 요청자 소유의 비공개 에이전트인지 먼저 본다(ADR-091). 지금의 위임 대상 사용 권한과 별도로 적용하며, 이 확인을
 * 통과하기 전에는 첨부를 만들거나 다시 쓰거나 경로를 넘기지 않는다. 저장하지 못하면 맡기지 않는다. 모델이 원문을 대신 옮겨 적게 두지
 * 않으려는 것이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class McpDelegateOriginal {

    static final String NOT_PRIVATE = "사용자가 보낸 글의 원문은 요청자의 비공개 에이전트에게만 넘길 수 있습니다.";
    static final String NO_USER_MESSAGE = "이 실행에는 사용자가 보낸 글이 없어 원문을 넘길 수 없습니다.";
    static final String NOT_SAVED = "사용자가 보낸 글을 저장하지 못해 맡기지 않았습니다.";

    private final AgentRepository agents;
    private final ConversationRepository conversations;
    private final ExecutionQuestions questions;
    private final SentTextAttachments sentTexts;


    /**
     * 원문 파일의 경로를 앞에 적은 지시다. 거절이면 도구 결과를 돌려준다.
     *
     * @param origin 이 호출을 낳은 실행. 그 트리의 루트가 받은 사용자 메시지를 넘긴다
     */
    Prepared prepare(CurrentUser user, AgentExecution origin, String agentCode, String task) {
        Optional<Agent> target = agents.findByCode(agentCode).filter(agent -> !agent.isDeleted());
        if (target.isEmpty() || !target.get().acceptsAttachmentsFrom(user.id())) {
            return Prepared.rejected("NOT_ALLOWED", NOT_PRIVATE, "원문을 넘기지 않았다고 사용자에게 알린다");
        }
        Long conversationId = origin.conversationId();
        Optional<Long> messageId = questions.messageIdOf(origin.treeRootId());
        if (conversationId == null || messageId.isEmpty()
            || conversations.findByIdAndUserIdAndDeletedAtIsNull(conversationId, user.id()).isEmpty()) {
            return Prepared.rejected("INVALID_INPUT", NO_USER_MESSAGE, "with_user_message 없이 맡긴다");
        }
        String file;
        try {
            file = sentTexts.pathOf(user.id(), conversationId, messageId.get());
        } catch (ApiException ex) {
            log.warn("could not store the sent text originExecutionId={} code={}", origin.id(), ex.code());
            return Prepared.rejected("NOT_SAVED", NOT_SAVED, McpToolService.SERVER_FAILURE_NEXT);
        }
        String head = "사용자가 보낸 글의 원문 파일: " + file + "\n"
            + "이 파일을 셸에서 복사해 원본으로 쓴다. 내용을 옮겨 적거나 요약해 원본으로 두지 않는다.\n\n";
        return new Prepared(head + task, null);
    }


    /** 앞에 원문 경로를 적은 지시나, 거절이면 도구 결과다. */
    record Prepared(String task, Map<String, Object> rejection) {
        static Prepared rejected(String code, String message, String next) {
            return new Prepared(
                null, McpToolService.jsonFailure(Map.of("code", code, "message", message), ToolFailureText.alternative(message, next)));
        }
    }
}
