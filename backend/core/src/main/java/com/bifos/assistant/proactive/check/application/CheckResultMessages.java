package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.nextturn.application.RoomNotices;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.followup.application.FollowUpSuggestions;
import com.bifos.assistant.proactive.check.application.dto.CheckResultFacts;
import com.bifos.assistant.proactive.check.application.dto.CheckResultFacts.Plugin;
import com.bifos.assistant.proactive.check.application.dto.CheckResultMaterial;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.port.CheckReportApprovalSource;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import com.bifos.assistant.usage.execution.application.dto.ConnectorToolName;
import com.bifos.assistant.usage.execution.application.dto.ToolOutcome;
import com.bifos.assistant.usage.execution.application.port.ConnectorToolNames;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 끝난 살펴보기의 결과 메시지를 만들어 기본 대화에 적는다(check-result-message 설계 「결과 메시지를 남기는 때(PR1)」).
 *
 * <p>turn 잠금을 푼 뒤, 점검 자리 정리보다 먼저 부른다(설계 DECISION13). 출처 사실, 제안 수, 승인 수를 읽어 {@link CheckResultLines} 로 줄을
 * 만들고, 다섯 칸이 모두 비면 적지 않는다. 사실 하나를 읽지 못하면 그 사실 없이 만든다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckResultMessages {

    /** Hermes {@code web} 도구 묶음의 읽기 도구다. 하나라도 성공했으면 웹을 한 곳으로 센다. */
    static final Set<String> WEB_READ_TOOLS = Set.of("web_search", "web_extract");

    static final String SHELL_NOTICE_BODY = "사람이 없는 실행이 실행 공간에서 명령을 실행했어요. 눌러서 실행 기록을 볼 수 있어요";
    static final String SHELL_NOTICE_BODY_CASUAL = "사람이 없는 실행이 실행 공간에서 명령을 실행했어. 눌러서 실행 기록을 볼 수 있어";

    private final ExecutionToolOutcomes toolOutcomes;
    private final ConnectorToolNames toolNames;
    private final SourceReadSummaries sourceReads;
    private final FollowUpSuggestions suggestions;
    private final CheckReportApprovalSource approvals;
    private final ConversationNotices notices;
    private final AgentService agents;
    private final RoomNotices roomNotices;
    private final NotificationService notifications;
    private final CheckNotificationPolicy policy;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /** 재료가 있으면 결과 메시지를 만들어 적는다. 재료가 없거나 다섯 칸이 모두 비면 적지 않는다. */
    void write(ProactiveCheckRun run, Long conversationId) {
        Optional<CheckResultMaterial> material = run.material();
        if (material.isEmpty()) {
            notifyShellUseOnly(run);
            return;
        }
        Long rootId = run.rootExecutionId();
        // 사람이 단추를 눌러 연 살펴보기는 지켜보고 있으므로 셸 사용을 세지 않는다
        CheckResultFacts facts = facts(run.event(), conversationId, rootId, material.get(), run.check().trigger().unattended());
        result(run.check().agentId(), rootId, material.get(), facts).ifPresentOrElse(
            result -> roomNotices.result(run.check().userId(), result),
            () -> notifyShellUse(run, facts.shellCalls()));
    }


    /**
     * 결과 재료가 없는 실행(결과 형식 오류, 시간이나 도구 한도로 중단)도 셸 계열을 썼으면 알린다. 예외로 끝난 실행도 이 길로 부른다.
     */
    void notifyShellUseOnly(ProactiveCheckRun run) {
        Long rootId = run.rootExecutionId();
        if (rootId == null || !run.check().trigger().unattended()) {
            return;
        }
        notifyShellUse(run, quietly("셸 호출 수", rootId, () -> toolOutcomes.shellCalls(rootId), 0L));
    }


    /**
     * 결과 메시지가 남지 않은 실행이 셸 계열을 썼으면 쓴 수와 실행 기록 링크가 있는 알림 하나로 알린다. 조용한 시간이면 알림 줄만 만들어 두고
     * 조용한 시간이 끝나는 시각에 낸다(스펙 REQ7). 알림의 갈 곳은 그 루트 실행의 실행 기록이다.
     */
    private void notifyShellUse(ProactiveCheckRun run, long shellCalls) {
        if (shellCalls <= 0) {
            return;
        }
        Long rootId = run.rootExecutionId();
        quietly("셸 사용 알림", rootId, () -> {
            transactions.executeWithoutResult(status -> notifications.notifyAt(
                run.check().userId(),
                NotificationKind.SHELL_USED,
                "셸 명령 " + shellCalls + "개를 실행했어요",
                NoticeBody.sentence(SHELL_NOTICE_BODY, SHELL_NOTICE_BODY_CASUAL),
                rootId == null ? null : NotificationTarget.execution(rootId),
                policy.unattendedNoticeAt(clock.instant())));
            return null;
        }, null);
    }


    /**
     * 판정한 재료와 그 트리의 출처 사실, 제안 수, 승인 수로 {@code CHECK} 결과 메시지를 만든다. 다섯 칸이 모두 비면 비어 있다. 승인 뒤 이어진 답
     * ({@link CheckSpotAnswerResults})도 같은 규칙으로 만든다.
     *
     * @param conversationId 점검 자리의 대화 번호. 승인 줄의 링크가 쓴다
     * @param rootId 그 결과를 낸 turn 의 루트 실행 번호
     * @param event 사건 실행이 살펴본 새 항목. 다른 계기와 이어진 답은 null
     */
    Optional<RoomResult> message(Long agentId, Long conversationId, Long rootId, EventBatch event, CheckResultMaterial material) {
        return result(agentId, rootId, material, facts(event, conversationId, rootId, material, false));
    }


    private Optional<RoomResult> result(Long agentId, Long rootId, CheckResultMaterial material, CheckResultFacts facts) {
        return CheckResultLines.build(material, facts)
            .map(built -> new RoomResult(RoomResult.VERSION, RoomResult.CHECK, agentOf(agentId), built.lines(), rootId,
                built.detail()));
    }


    private CheckResultFacts facts(
        EventBatch event, Long conversationId, Long rootId, CheckResultMaterial material, boolean countShell) {
        Map<String, ToolOutcome> outcomes = rootId == null ? Map.of() : quietly("도구 사건", rootId, () -> toolOutcomes.ofTree(rootId), Map.of());
        boolean webRead = WEB_READ_TOOLS.stream().map(outcomes::get).anyMatch(each -> each != null && each.anySucceeded());
        boolean needsUrls = material.newFindings().stream().anyMatch(each -> each.sourceUrl() != null);
        List<String> urls = rootId == null || !needsUrls
            ? List.of()
            : quietly("웹 원문 주소", rootId, () -> sourceReads.readUrlsOfTree(rootId), List.of());
        long proposed = rootId == null ? 0
            : quietly("제안 수", rootId, () -> suggestions.countProposedBy(toolOutcomes.treeIds(rootId)), 0L);
        long waiting = rootId == null ? 0 : quietly("승인 수", rootId, () -> approvals.waitingCount(rootId), 0L);
        String spot = waiting == 0 ? null
            : quietly("점검 자리", rootId, () -> notices.publicIdOf(conversationId).map(UUID::toString).orElse(null), null);
        long shell = rootId == null || !countShell ? 0
            : quietly("셸 호출 수", rootId, () -> toolOutcomes.shellCalls(rootId), 0L);
        return new CheckResultFacts(plugins(outcomes, rootId), webRead, Set.copyOf(urls), event, proposed, waiting, spot, shell);
    }


    /** 플러그인 도구의 결과를 플러그인마다 묶는다. 처음 끝난 차례다. */
    private List<Plugin> plugins(Map<String, ToolOutcome> outcomes, Long rootId) {
        if (outcomes.isEmpty()) {
            return List.of();
        }
        Map<String, ConnectorToolName> names = quietly("플러그인 이름", rootId, () -> toolNames.namesOf(outcomes.keySet()), Map.of());
        Map<String, Plugin> plugins = new LinkedHashMap<>();
        outcomes.forEach((tool, outcome) -> {
            ConnectorToolName name = names.get(tool);
            if (name == null || name.connectorId() == null) {
                return;
            }
            plugins.merge(
                name.connectorId(),
                new Plugin(name.connectorId(), name.service(), outcome.anySucceeded(), outcome.failed() > 0),
                (left, right) -> new Plugin(left.connectorId(), left.title(), left.succeeded() || right.succeeded(),
                    left.failed() || right.failed()));
        });
        return List.copyOf(plugins.values());
    }


    /** 에이전트 이름표다. 읽지 못하거나 없으면 null 이고 화면은 「비서」 로 그린다. */
    RoomResult.Agent agentOf(Long agentId) {
        return quietly("에이전트", agentId, () -> agents.findById(agentId)
            .map(CheckResultMessages::identity)
            .orElse(null), null);
    }


    private static RoomResult.Agent identity(Agent agent) {
        return new RoomResult.Agent(agent.code(), agent.name(), agent.icon(), agent.color() == null ? null : agent.color().name());
    }


    /** 사실 하나를 읽는다. 실패하면 로그를 남기고 빈 값을 쓴다. 결과 메시지 전체를 버리지 않는다. */
    private static <T> T quietly(String what, Long id, Supplier<T> read, T fallback) {
        try {
            return read.get();
        } catch (RuntimeException ex) {
            log.warn("결과 메시지의 사실을 읽지 못했다 what={} id={} error={}", what, id, ex.getClass().getSimpleName());
            return fallback;
        }
    }
}
