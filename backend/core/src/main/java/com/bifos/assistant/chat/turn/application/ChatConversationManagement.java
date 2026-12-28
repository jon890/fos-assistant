package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.modelchoice.application.ModelCategoryChoices;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.conversation.application.FoundLinks;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.port.CheckReportErasure;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.dto.ConversationDeleted;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** 대화의 제목과 모델 선택, 생성과 삭제를 맡는다. */
@Component
@RequiredArgsConstructor
class ChatConversationManagement {
    private final ConversationRepository conversations;
    private final ConversationWriter conversationWriter;
    private final ConversationAccess access;
    private final AgentService agents;
    private final ModelTierService modelTiers;
    private final ModelCategoryChoices categoryChoices;
    private final ModelSettingStore modelSettings;
    private final Clock clock;
    private final PendingMessageStore pendingMessages;
    private final FoundLinks foundLinks;
    private final DecisionFeedbackRecorder feedback;
    private final CheckReportErasure checkReports;
    private final ConversationEntry entry;
    private final RoomConversations rooms;
    private final ApplicationEventPublisher events;
    private final AppUserRepository users;


    /** 예약 작업 발화가 미리 만들었다가 쓰지 않은 대화만 부른다. 메시지가 있으면 지우지 않는다. */
    boolean discardEmptyTaskConversation(Long conversationId) {
        return conversations.discardEmptyTaskConversation(conversationId) == 1;
    }


    /**
     * 대화 이름 바꾸기는 모든 대화에서 거절한다(single-chat-ui spec REQ2, DECISION35). 기본 대화는 이름이 없고 보관함은 지우기만 둔다.
     * 남의 대화와 없는 대화는 지금처럼 {@code CONVERSATION_NOT_FOUND} 다.
     */
    Conversation rename(CurrentUser user, Long conversationId) {
        access.requireOwn(user, conversationId);
        throw new ApiException(ErrorCode.VALIDATION_FAILED, "conversations cannot be renamed");
    }


    /**
     * 대화가 고른 범주와 칸을 저장하고 그 쌍을 요청자의 기본값으로도 남긴다. 칸을 고르는 모드만 받는다.
     *
     * <p>ChatGPT 가 고른 thinking 시간을 다음 대화에 남기듯, 고른 쌍이 다음 새 대화의 처음 위치가 된다
     * (ADR-20261101 / model-setting 의 「기본 칸」). 부르는 쪽({@code ChatService})의 트랜잭션 안에서 대화 줄을 잠그고 함께 바꾼다.
     * 범주를 바꾸면 바꾼 범주에서 이어 쓸 칸을 그 자리에서 정한다(Claude 구독 설계 「범주 고르기」).
     *
     * @param category 빈 글이면 공용 범주, null 이면 지금 범주를 그대로 두고 칸만 바꾼다
     */
    Conversation chooseModelTier(
        CurrentUser user, Long conversationId, ModelSelectionMode mode, ModelTier tier, String category) {
        access.requireOwn(user, conversationId);
        if (mode != ModelSelectionMode.TIER) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "invalid model tier selection");
        }
        // 아래에서 사용자의 기본 칸도 고친다. 「내 파일」 지우기처럼 사용자 행부터 잠그는 일과 서로를 기다리지 않게 대화 행보다 먼저 잠근다
        users.findByIdForUpdate(user.id());
        Conversation conversation = conversations.findActiveForUpdate(conversationId, user.id())
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));
        Agent agent = agents.requireStartable(
            user, agents.requireById(conversation.agentId()).code());
        String target = category == null || category.isBlank() ? null : category.strip();
        String starting = modelTiers.startingChoice(user).category();
        CategoryChoice choice = categoryChoices.choose(
            user, agent, modelSettings.read(), conversation, starting, category != null, target, tier);
        if (choice.category() == null && choice.tier() != null) {
            modelTiers.resolveTier(choice.tier(), agent);
        }
        if (conversations.chooseModelIfActive(conversationId, user.id(), mode, choice.tier(), choice.category()) == 0) {
            throw new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
        }
        modelTiers.saveUserDefault(user, choice);
        return access.requireOwn(user, conversationId);
    }


    /** 예약 작업 발화가 그 대화를 작업의 단계로 고르게 한다. 부르는 쪽의 트랜잭션이 있으면 그 안에서 바꾼다. */
    void chooseTierForTask(Long conversationId, ModelTier tier) {
        conversationWriter.chooseTierForTask(conversationId, tier);
    }


    void delete(CurrentUser user, Long conversationId) {
        requireNotRoom(access.requireOwn(user, conversationId));
        if (conversationWriter.deleteIfActive(conversationId, user.id(), clock.instant()) == 0) {
            throw new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
        }
        // 지운 대화에는 더 보낼 수 없다. 남기면 기동 확인이 보낼 수 없는 행을 계속 만난다.
        pendingMessages.clear(conversationId);
        // 비서가 찾은 주소의 기록도 대화와 함께 지운다(스펙 agent-found-image DECISION16).
        foundLinks.clear(conversationId);
        // 판단 피드백은 사용자의 기록이다. 대화를 지우면 그 대화에서 나온 제안의 사건도 함께 지운다.
        feedback.forgetConversation(user.id(), conversationId);
        // 살펴보기 보고에는 메일에서 읽은 사실이 들 수 있다. 사용자가 점검 자리를 지우면 그 보고도 함께 지운다
        checkReports.eraseReports(user.id(), conversationId);
        // 지운 대화의 카드는 사람이 닫을 수 없다. 열어 두면 브라우저가 사람 차지로 남으므로 커밋한 뒤 받는 쪽이 닫는다.
        events.publishEvent(new ConversationDeleted(conversationId));
    }


    /**
     * 메시지 없이 제목이 빈 대화를 만든다.
     *
     * <p>사진을 먼저 올리거나 첫 메시지 전에 모델을 고르려면 대화가 먼저 있어야 한다. 에이전트는 보내기의 새 대화와 같게
     * 요청자의 기본 비서다({@link ConversationEntry}). 사진을 받지 않는 에이전트는 보낼 때 거절한다.
     * 제목은 첫 메시지가 정한다.
     */
    Conversation startEmpty(CurrentUser user, String agentCode) {
        Agent agent = entry.startAgent(user, agentCode);
        return conversations.save(Conversation.startedBy(user.id(), "", agent.id(), clock.instant()));
    }


    /**
     * 사람이 빈 대화를 만들 때 쓴다. 새 대화 대신 요청자의 기본 대화를 연다(single-chat-ui spec REQ1). 기본 비서가 없으면
     * {@code AGENT_NOT_FOUND} 다.
     */
    Conversation openRoom(CurrentUser user) {
        return rooms.findOrCreate(user);
    }


    /** 대화방은 지울 수 없다(docs/features/agent/agent-team/spec.md 의 REQ8). 화면은 그 메뉴를 그리지 않는다. */
    private static void requireNotRoom(Conversation conversation) {
        if (conversation.purpose() == ConversationPurpose.ROOM) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the room cannot be renamed or deleted");
        }
    }
}
