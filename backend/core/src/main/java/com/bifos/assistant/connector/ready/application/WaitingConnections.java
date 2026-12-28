package com.bifos.assistant.connector.ready.application;

import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import com.bifos.assistant.connector.site.application.dto.ConnectorReadiness;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectionResumeStatus;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectionResumes;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 준비를 기다리는 연결 카드를 사용자의 새 글에 답하는 비서에게 알리고, 비서가 그 알림을 받으면 기다림을 끝낸다. 받기 전에 실패하거나 멈추면 기다림이 남는다. 하위 작업의 카드는 새 글과 상관없이 이어 가므로 뺀다.
 *
 * <p>비서가 그 글을 이어 달라는 뜻으로 보면 {@link #decide} 로 정하고, 그 답을 마친 뒤 기다림을 다시 건다. 정한 것은 답이 도는 동안만 메모리에 둔다. 그사이 서버가 내려가면 답도
 * 끝나지 않으므로 이어 가지 않는다.
 */
@Component
@RequiredArgsConstructor
class WaitingConnections implements WaitingConnectionsSource, ConnectionResumes {

    static final String HEADER = "# 연결 준비를 기다리던 일";
    private static final String GUIDE = "사용자가 아래 서비스의 연결을 마쳤고, 쓸 준비가 끝나면 서버가 앞서 부탁한 일을 이어 가려고 기다리고 있었다. 사용자가 이번 글을 보내, 이어 갈지는 이번 답에서 네가 정한다. "
        + "이번 글에 먼저 답한다. 이번 글이 그 일을 그대로 하거나 이어서 해 달라는 뜻이면, 쓸 수 있는 서비스는 이번 답에서 이어서 하고, connector_id 가 적힌 서비스는 그 값으로 connection_resume 을 부른다. "
        + "그러면 준비가 끝난 뒤 저절로 이어 가므로 준비된 뒤 다시 부탁해 달라고 하지 않는다. "
        + "다른 일을 부탁한 글이면 connection_resume 을 부르지 않고 그 일을 한 뒤, 앞서 부탁한 일은 저절로 이어서 하지 않는다고 한 줄로 알린다. 그만두라는 글이면 부르지도 하지도 않는다. "
        + "바라는지 알 수 없으면 부르지 않고 답 끝에 이어서 할지 한 번 묻는다.";

    private final ConnectorHandoffRepository rows;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ConnectedPlugins plugins;
    private final ConnectorHandoffs handoffs;
    private final ConversationNotices notices;
    /** 안내받은 실행이 도는 동안, 그 실행이 준비 중이라고 안내받은 카드마다 이어 가기로 정했는가다. 최근 카드가 앞이다. */
    private final Map<Long, Map<UUID, Boolean>> deciding = new ConcurrentHashMap<>();


    @Override
    public Optional<WaitingNotice> notice(CurrentUser owner, Long conversationId) {
        List<ConnectorAction> waiting = rows.findAwaitingReadyIn(owner.id(), conversationId).stream()
            .filter(action -> subtaskExecutions.findSubtaskId(action.originExecutionId()) == null)
            .toList();
        if (waiting.isEmpty()) {
            return Optional.empty();
        }
        Map<UUID, ConnectorReadiness> states = new LinkedHashMap<>();
        waiting.forEach(action -> states.put(action.publicId(), readinessOf(action)));
        String text = HEADER + "\n\n" + GUIDE + "\n"
            + waiting.stream().map(action -> line(action, states.get(action.publicId()))).distinct().collect(Collectors.joining("\n"));
        return Optional.of(new WaitingNotice(text, List.copyOf(states.keySet()),
            states.entrySet().stream().filter(state -> preparing(state.getValue())).map(Map.Entry::getKey).toList()));
    }


    @Override
    public void told(WaitingNotice notice, Long executionId) {
        Map<UUID, Boolean> told = new LinkedHashMap<>();
        notice.handoffIds().reversed().forEach(id -> rows.findByPublicId(id).ifPresent(action -> {
            // 다른 까닭으로 먼저 끝난 기다림은 다시 걸지 않는다
            if (handoffs.endWaiting(action, HandoffOutcome.MOVED_ON) && notice.preparingIds().contains(id)) {
                told.put(id, false);
            }
        }));
        if (!told.isEmpty()) {
            deciding.put(executionId, told);
        }
    }


    /** 같은 서비스의 카드가 여럿이면 최근 것 하나만 받는다. 카드마다 이어 가면 같은 일을 되풀이한다. */
    @Override
    public ConnectionResumeStatus decide(Long executionId, String connectorId, boolean resume) {
        ConnectorAction action = deciding.getOrDefault(executionId, Map.of()).keySet().stream().flatMap(id -> rows.findByPublicId(id).stream())
            .filter(card -> connectorId.equals(ServiceConnectArgs.connectorOf(card))).findFirst().orElse(null);
        if (action == null) {
            return ConnectionResumeStatus.NOT_WAITING;
        }
        // 안내한 뒤 준비가 끝났어도 이 답은 그 도구 없이 시작했으므로 다음 확인이 이어 가게 둔다
        ConnectorReadiness state = readinessOf(action);
        boolean possible = state == ConnectorReadiness.USABLE || preparing(state);
        boolean decided = deciding.computeIfPresent(executionId, (id, cards) -> {
            Map<UUID, Boolean> changed = new LinkedHashMap<>(cards);
            changed.put(action.publicId(), resume && possible);
            return changed;
        }) != null;
        if (!decided) {
            return ConnectionResumeStatus.NOT_WAITING;
        }
        if (!resume) {
            return ConnectionResumeStatus.WILL_NOT_RESUME;
        }
        if (!possible) {
            return ConnectionResumeStatus.PREPARATION_FAILED;
        }
        return state == ConnectorReadiness.UNVERIFIED ? ConnectionResumeStatus.WILL_RESUME_AFTER_CHECK : ConnectionResumeStatus.WILL_RESUME;
    }


    @Override
    public void finished(Long executionId, boolean answered) {
        Map<UUID, Boolean> decided = deciding.remove(executionId);
        if (decided == null || !answered) {
            return;
        }
        decided.forEach((id, resume) -> {
            if (resume) {
                rows.findByPublicId(id).ifPresent(handoffs::waitAgain);
            }
        });
    }


    @Override
    public void failedAfterTold(WaitingNotice notice) {
        notice.handoffIds().stream().flatMap(id -> rows.findByPublicId(id).stream())
            // 다른 까닭으로 먼저 끝난 기다림은 그쪽이 알렸다
            .filter(action -> action.handoff().outcome() == HandoffOutcome.MOVED_ON)
            .forEach(action -> notices.post(action.conversationId(), ConnectedTexts.answerFailed(handoffs.titleOf(ServiceConnectArgs.connectorOf(action)))));
    }


    private ConnectorReadiness readinessOf(ConnectorAction action) {
        return plugins.readinessOf(action.userId(), ServiceConnectArgs.connectorOf(action), action.agentId());
    }


    /** 아직 쓸 수 없지만 준비가 끝나거나 사용자가 다시 확인하면 쓸 수 있게 될 수 있는가. {@link ReadyContinuations} 가 기다림을 남겨 두는 상태와 같다. */
    private static boolean preparing(ConnectorReadiness readiness) {
        return switch (readiness) {
            case PREPARING, UNATTACHED, UNVERIFIED -> true;
            case USABLE, FAILED, GONE -> false;
        };
    }


    private String line(ConnectorAction action, ConnectorReadiness readiness) {
        String connectorId = ServiceConnectArgs.connectorOf(action);
        String state = switch (readiness) {
            case USABLE -> "준비가 끝나 쓸 수 있다";
            case PREPARING, UNATTACHED -> "아직 준비 중이라 쓸 수 없다";
            // 저절로 풀리지 않는다. 준비 중이라고 하면 사용자가 끝나지 않을 준비를 기다린다
            case UNVERIFIED -> "연결 확인이 실패해 쓸 수 없다. 외부 서비스 연결에서 다시 확인해야 한다";
            case FAILED -> "준비를 마치지 못했다. 외부 서비스 연결에서 다시 확인해야 한다";
            case GONE -> "연결이 끊겼다";
        };
        return "- " + handoffs.titleOf(connectorId) + ": " + state + (preparing(readiness) ? " (connector_id " + connectorId + ")" : "");
    }
}
