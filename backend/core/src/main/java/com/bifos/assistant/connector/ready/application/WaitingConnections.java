package com.bifos.assistant.connector.ready.application;

import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.domain.ConnectedTexts;
import com.bifos.assistant.chat.turn.application.port.WaitingConnectionsSource;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.chat.turn.application.dto.WaitingNotice;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 준비를 기다리는 연결 카드를 사용자의 새 글에 답하는 비서에게 알리고, 비서가 그 알림을 받으면 기다림을 끝낸다. 받기 전에 실패하거나 멈추면 기다림이 남는다. 하위 작업의 카드는 새 글과 상관없이 이어 가므로 뺀다. */
@Component
@RequiredArgsConstructor
class WaitingConnections implements WaitingConnectionsSource {

    static final String HEADER = "# 연결 준비를 기다리던 일";
    private static final String GUIDE = "사용자가 아래 서비스의 연결을 마쳤고, 쓸 준비가 끝나면 서버가 앞서 부탁한 일을 이어 가려고 기다리고 있었다. 사용자가 이번 글을 보내 서버는 그 일을 저절로 이어 가지 않는다. "
        + "이번 글에 먼저 답한다. 이번 글과 앞 대화로 보아 그 일을 계속 바라면, 쓸 수 있는 서비스는 이번 답에서 이어서 하고 준비 중인 서비스는 준비된 뒤 다시 말해 달라고 알린다. "
        + "그만두라는 글이면 하지 않는다. 바라는지 알 수 없으면 답 끝에 이어서 할지 한 번 묻는다.";

    private final ConnectorHandoffRepository rows;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ConnectedPlugins plugins;
    private final ConnectorHandoffs handoffs;
    private final ConversationNotices notices;


    @Override
    public Optional<WaitingNotice> notice(CurrentUser owner, Long conversationId) {
        List<ConnectorAction> waiting = rows.findAwaitingReadyIn(owner.id(), conversationId).stream()
            .filter(action -> subtaskExecutions.findSubtaskId(action.originExecutionId()) == null)
            .toList();
        if (waiting.isEmpty()) {
            return Optional.empty();
        }
        String text = HEADER + "\n\n" + GUIDE + "\n" + waiting.stream().map(this::line).distinct().collect(Collectors.joining("\n"));
        return Optional.of(new WaitingNotice(text, waiting.stream().map(ConnectorAction::publicId).toList()));
    }


    @Override
    public void told(WaitingNotice notice) {
        notice.handoffIds().forEach(id -> rows.findByPublicId(id).ifPresent(action -> handoffs.endWaiting(action, HandoffOutcome.MOVED_ON)));
    }


    @Override
    public void failedAfterTold(WaitingNotice notice) {
        notice.handoffIds().stream().flatMap(id -> rows.findByPublicId(id).stream())
            // 다른 까닭으로 먼저 끝난 기다림은 그쪽이 알렸다
            .filter(action -> action.handoff().outcome() == HandoffOutcome.MOVED_ON)
            .forEach(action -> notices.post(action.conversationId(), ConnectedTexts.answerFailed(handoffs.titleOf(ServiceConnectArgs.connectorOf(action)))));
    }


    private String line(ConnectorAction action) {
        String state = switch (plugins.readinessOf(action.userId(), ServiceConnectArgs.connectorOf(action), action.agentId())) {
            case USABLE -> "준비가 끝나 쓸 수 있다";
            case PREPARING, UNATTACHED -> "아직 준비 중이라 쓸 수 없다";
            // 저절로 풀리지 않는다. 준비 중이라고 하면 사용자가 끝나지 않을 준비를 기다린다
            case UNVERIFIED -> "연결 확인이 실패해 쓸 수 없다. 외부 서비스 연결에서 다시 확인해야 한다";
            case FAILED -> "준비를 마치지 못했다. 외부 서비스 연결에서 다시 확인해야 한다";
            case GONE -> "연결이 끊겼다";
        };
        return "- " + handoffs.titleOf(ServiceConnectArgs.connectorOf(action)) + ": " + state;
    }
}
