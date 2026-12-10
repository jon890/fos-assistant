package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.lock.application.dto.BrowserHandedWork;
import com.bifos.assistant.browser.lock.application.dto.BrowserWork;
import com.bifos.assistant.browser.lock.application.port.BrowserOwnerLabels;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffSiteNames;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.infra.SubtaskTexts;
import com.bifos.assistant.usage.execution.application.dto.ConnectorToolName;
import com.bifos.assistant.usage.execution.application.port.ConnectorToolNames;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 화면 위 띠에 보일 일의 이름을 고른다(docs/features/browser/browser-lock/design.md 의 「띠의 일 이름」, 설계 DECISION22).
 *
 * <p>하위 작업은 하위 작업 이름, 대화의 답과 예약 작업은 대화 제목(없으면 에이전트 이름), 먼저 살펴보기는 「먼저 살펴보기」, 승인한 실행은 승인 카드의 도구
 * 이름, 부탁받은 차례는 가장 최근 카드의 사이트와 단계다. 모두 그 사용자의 행에서만 고른다. 지운 대화와 점검 자리처럼 화면에서 열 수 없는 대화는 대화 번호를 뺀다.
 * 이름은 로그에 남기지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorBrowserOwnerLabels implements BrowserOwnerLabels {

    static final String CHECK = "먼저 살펴보기";
    static final String PAYMENT = "결제";
    static final String AGENT = "에이전트";

    /** 부탁 카드의 단계 이름이다. 띠가 「쿠팡 로그인」 처럼 사이트 이름 뒤에 붙인다. */
    private static final Map<HandoffNeed, String> STEPS = Map.ofEntries(
        Map.entry(HandoffNeed.LOGIN, "로그인"),
        Map.entry(HandoffNeed.SIMPLE_AUTH, "간편인증"),
        Map.entry(HandoffNeed.CAPTCHA, "보안 확인"),
        Map.entry(HandoffNeed.DEVICE_CHECK, "기기 인증"),
        Map.entry(HandoffNeed.BOT_CHECK, "자동 접속 확인"),
        Map.entry(HandoffNeed.UNEXPECTED_PAGE, "화면 확인"),
        Map.entry(HandoffNeed.PAYMENT, "결제"),
        Map.entry(HandoffNeed.PAYMENT_AUTH, "결제 인증"),
        Map.entry(HandoffNeed.TAB_CHECK, "탭 확인"),
        Map.entry(HandoffNeed.HUMAN_STEP, "마지막 단추"));

    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts subtaskTexts;
    private final AgentExecutionRepository executions;
    private final ConversationRepository conversations;
    private final AgentService agents;
    private final ConnectorActionRepository actions;
    private final ProductOfferRepository offers;
    private final ConnectorHandoffRepository handoffs;
    private final ConnectorBrowserHumanCards humanCards;
    private final HandoffSiteNames siteNames;
    private final ConnectorToolNames toolNames;


    @Override
    @Transactional(readOnly = true)
    public Optional<BrowserWork> work(Long userId, String holderKey) {
        Optional<Long> subtaskId = BrowserTurnKeys.subtaskId(holderKey);
        if (subtaskId.isPresent()) {
            return subtasks.findById(subtaskId.get()).filter(row -> Objects.equals(row.userId(), userId))
                .map(row -> new BrowserWork(subtaskTexts.name(row), openable(userId, row.conversationId()).orElse(null), null));
        }
        Optional<UUID> actionId = BrowserTurnKeys.actionId(holderKey);
        if (actionId.isPresent()) {
            return actions.findByPublicId(actionId.get()).filter(action -> Objects.equals(action.userId(), userId))
                .map(action -> new BrowserWork(approvalTitle(action), openable(userId, action.conversationId()).orElse(null), null));
        }
        Optional<UUID> offerId = BrowserTurnKeys.offerId(holderKey);
        if (offerId.isPresent()) {
            return offers.findByPublicIdAndUserId(offerId.get(), userId)
                .map(offer -> new BrowserWork(PAYMENT, openable(userId, offer.conversationId()).orElse(null), null));
        }
        return BrowserTurnKeys.rootId(holderKey).flatMap(executions::findById).filter(run -> Objects.equals(run.userId(), userId))
            .flatMap(run -> conversation(userId, run.conversationId()))
            .map(this::turnWork);
    }


    @Override
    public Optional<BrowserHandedWork> handed(Long userId, Instant since, Instant humanActiveAt) {
        // 사이트 이름이 탭 주소를 읽을 수 있어 트랜잭션 밖에서 부른다(HandoffSiteNames)
        List<ConnectorAction> cards = handoffs.findOpenHandoffsSince(userId, since).stream()
            .filter(card -> humanCards.charges(card, since, humanActiveAt))
            .toList();
        if (cards.isEmpty()) {
            return Optional.empty();
        }
        ConnectorAction latest = cards.getFirst();
        String step = STEPS.getOrDefault(latest.handoff().need(), "");
        String site = siteNames.of(latest);
        String label = step.isEmpty() ? site : site + " " + step;
        UUID conversationId = openable(userId, latest.conversationId()).orElse(null);
        return Optional.of(new BrowserHandedWork(new BrowserWork(label, conversationId, latest.publicId()), cards.size() - 1));
    }


    private BrowserWork turnWork(Conversation conversation) {
        if (conversation.purpose() != null && conversation.purpose().isCheck()) {
            return new BrowserWork(CHECK, null, null);
        }
        String title = conversation.title();
        String label = title == null || title.isBlank() || Conversation.UNREADABLE_TITLE.equals(title)
            ? agents.findById(conversation.agentId()).map(Agent::name).orElse(AGENT)
            : title;
        return new BrowserWork(label, openId(conversation).orElse(null), null);
    }


    private String approvalTitle(ConnectorAction action) {
        if (ControlPlaneActions.CONNECTOR_ID.equals(action.connectorId())) {
            return ControlPlaneActions.TITLE;
        }
        String tool = action.hermesTool();
        ConnectorToolName name = tool == null ? null : toolNames.namesOf(List.of(tool)).get(tool);
        if (name == null) {
            return siteNames.of(action);
        }
        return name.title() == null || name.title().isBlank() ? name.service() : name.title();
    }


    private Optional<Conversation> conversation(Long userId, Long conversationId) {
        return conversationId == null ? Optional.empty() : conversations.findByIdAndUserIdAndDeletedAtIsNull(conversationId, userId);
    }


    /** 화면에서 열 수 있는 그 사용자의 대화면 공개 번호다. */
    private Optional<UUID> openable(Long userId, Long conversationId) {
        return conversation(userId, conversationId).flatMap(ConnectorBrowserOwnerLabels::openId);
    }


    private static Optional<UUID> openId(Conversation conversation) {
        return conversation.purpose() != null && conversation.purpose().isCheck() ? Optional.empty() : Optional.ofNullable(conversation.publicId());
    }
}
