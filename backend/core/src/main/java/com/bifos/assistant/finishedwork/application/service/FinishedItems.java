package com.bifos.assistant.finishedwork.application.service;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.action.domain.ApprovalGroupKey;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.approval.application.dto.FinishedApproval;
import com.bifos.assistant.connector.handoff.application.dto.FinishedTaskCard;
import com.bifos.assistant.finishedwork.application.dto.WriteTurn;
import com.bifos.assistant.finishedwork.domain.WriteAction;
import com.bifos.assistant.finishedwork.domain.type.FinishedKind;
import com.bifos.assistant.finishedwork.domain.type.FinishedState;
import com.bifos.assistant.shared.contract.common.ChatPlace;
import com.bifos.assistant.shared.contract.chat.FinishedDetail;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.shared.contract.chat.FinishedKindView;
import com.bifos.assistant.shared.contract.chat.FinishedLine;
import com.bifos.assistant.shared.contract.chat.FinishedMember;
import com.bifos.assistant.shared.contract.chat.FinishedStateView;
import com.bifos.assistant.shared.contract.common.AgentLabelView;
import com.bifos.assistant.shared.contract.common.MessageFile;
import com.bifos.assistant.followup.application.dto.ClosedFollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.worklog.application.dto.SettledWorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 원본 기록을 완료한 일 줄로 바꾼다. 규칙은 docs/features/chat/todo-screen/design.md 의 「줄이 되는 것과 되지 않는 것(PR1)」 과 「펼친 내용(PR1)」 이
 * 갖는다. 한 번의 응답을 만들 때마다 새로 만든다.
 *
 * <ul>
 * <li>카드에 묶인 쓰기와 승인은 그 카드가 범위 안에 끝났고 사람이 있으면 그 맡긴 일 줄의 안 줄이 되고, 끝나지 않았으면 아직 보이지 않는다.
 * <li>사람이 없는 카드 안의 승인은 따로 승인한 일 줄이고, 그 안의 쓰기는 보이지 않는다(todo-screen 스펙 DECISION21, DECISION24).
 * <li>승인과 쓰기는 범위 첫 순간보다 앞의 것까지 받는다. 범위 안에 끝난 맡긴 일의 안 줄은 범위 앞의 것도 보이고, 따로 줄은 범위 안에 끝난 것만이다.
 * <li>승인 카드를 거친 쓰기는 승인한 일 쪽만 줄이다. 작업 기록의 승인 카드 줄은 키 앞붙임으로 뺀다.
 * <li>따로 줄이 되는 쓰기는 같은 부탁과 날짜마다 한 줄이다. 제목은 답의 첫 문장이나 부탁한 말이고, 동작은 펼친 안 줄에만 있다(todo-screen 스펙 DECISION25).
 * </ul>
 */
final class FinishedItems {
    private static final List<String> CARD_PREFIXES = List.of(ConnectorWorkLogs.CARD_PREFIX, ConnectorWorkLogs.BROWSER_CARD_PREFIX);

    private final ZoneId zone;
    private final Instant from;
    private final Instant to;
    private final Map<Long, Long> roots;
    private final Set<Long> attendedRoots;
    private final Map<Long, ConversationFact> conversations;
    private final Map<UUID, ConversationFact> conversationsByPublicId;
    private final Map<String, String> results;
    private final Map<String, List<MessageFile>> files;
    private final Map<Long, WriteTurn> turns;


    /**
     * @param roots 실행 번호마다 트리 루트 번호
     * @param attendedRoots 사람이 있는 루트 번호
     * @param results 끝난 맡긴 일 카드 열쇠마다 결과 답의 첫 문장
     * @param files 끝난 맡긴 일 카드 열쇠마다 결과를 전한 답의 결과물 파일
     * @param turns 쓰기와 이름 없는 완료 카드의 트리 루트 번호마다 그 답과 원래 부탁
     */
    FinishedItems(ZoneId zone, Instant from, Instant to, Map<Long, Long> roots, Set<Long> attendedRoots, Map<Long, ConversationFact> conversations,
        Map<UUID, ConversationFact> conversationsByPublicId, Map<String, String> results, Map<String, List<MessageFile>> files,
        Map<Long, WriteTurn> turns) {
        this.zone = zone;
        this.from = from;
        this.to = to;
        // 대화 없는 줄은 null 열쇠로 찾는다. 불변 맵은 null 열쇠를 받지 않아 옮겨 담는다.
        this.roots = new HashMap<>(roots);
        this.attendedRoots = attendedRoots;
        this.conversations = new HashMap<>(conversations);
        this.conversationsByPublicId = new HashMap<>(conversationsByPublicId);
        this.results = results;
        this.files = files;
        this.turns = turns;
    }


    List<FinishedItem> build(List<FinishedTaskCard> cards, List<ClosedFollowUp> followUps, List<FinishedApproval> approvals,
        List<SettledWorkLog> writes) {
        Map<Long, FinishedTaskCard> cardOfExecution = new HashMap<>();
        Map<UUID, FinishedTaskCard> cardOfAction = new HashMap<>();
        cards.forEach(card -> {
            card.executionIds().forEach(id -> cardOfExecution.put(id, card));
            card.actionIds().forEach(id -> cardOfAction.put(id, card));
        });
        Map<String, List<FinishedLine>> lines = new HashMap<>();
        List<FinishedItem> items = new ArrayList<>();
        List<FinishedApproval> standalone = new ArrayList<>();
        for (FinishedApproval approval : approvals) {
            FinishedTaskCard card = cardOfAction.get(approval.publicId());
            if (card == null || !attended(card)) {
                if (!approval.endedAt().isBefore(from)) {
                    standalone.add(approval);
                }
            } else if (shown(card) && approval.executed()) {
                // 카드 안의 그만둔 승인과 실행하지 못한 승인은 그 카드의 상태(그만둠, 확인 전 대기)에 든다
                lines.computeIfAbsent(card.key(), key -> new ArrayList<>()).add(new FinishedLine(kindOf(FinishedKind.APPROVAL),
                    approval.title(), approval.pluginName(), stateView(stateOf(approval)), approval.endedAt()));
            }
        }
        List<SettledWorkLog> own = new ArrayList<>();
        for (SettledWorkLog write : writes) {
            if (throughCard(write)) {
                continue;
            }
            FinishedTaskCard card = write.executionId() == null ? null : cardOfExecution.get(write.executionId());
            if (card != null) {
                if (shown(card)) {
                    lines.computeIfAbsent(card.key(), key -> new ArrayList<>()).add(line(write));
                }
            } else if (!write.resultAt().isBefore(from)
                && attended(write.executionId(), conversationsByPublicId.get(write.conversationPublicId()))) {
                own.add(write);
            }
        }
        turnGroups(own).forEach(group -> items.add(agent(group)));
        cards.stream().filter(this::shown).forEach(card -> items.add(task(card, lines.getOrDefault(card.key(), List.of()))));
        followUps.forEach(followUp -> items.add(followUp(followUp)));
        groups(standalone).forEach(group -> items.add(group.size() == 1 ? approval(group.getFirst()) : approvals(group)));
        items.sort(Comparator.comparing(FinishedItem::finishedAt).reversed().thenComparing(FinishedItem::key));
        return items;
    }


    /** 승인 카드를 거친 쓰기인가. 승인한 일 쪽이 줄이 된다. */
    static boolean throughCard(SettledWorkLog write) {
        return CARD_PREFIXES.stream().anyMatch(write.sourceKey()::startsWith);
    }


    /** 범위 안에 끝났고 사람이 있으며, 사람이 확인하지 않은 실행하지 못한 승인이 남지 않은 카드다. 남았으면 보드의 대기 열에 있다. */
    private boolean shown(FinishedTaskCard card) {
        return card.finishedAt() != null && !card.finishedAt().isBefore(from) && card.finishedAt().isBefore(to) && attended(card)
            && !card.pendingRefusal();
    }


    private boolean attended(FinishedTaskCard card) {
        return attended(card.anchorExecutionId(), conversations.get(card.conversationId()));
    }


    /** 사람이 있는 실행인가. 트리 루트가 사람이 있는 실행이고 점검 대화가 아니어야 한다. 루트를 찾지 못하면 사람이 없다. */
    private boolean attended(Long executionId, ConversationFact conversation) {
        Long root = executionId == null ? null : roots.get(executionId);
        return root != null && attendedRoots.contains(root) && (conversation == null || !conversation.check());
    }


    private FinishedItem task(FinishedTaskCard card, List<FinishedLine> inner) {
        FinishedState state = switch (card.state()) {
            case SUCCEEDED -> FinishedState.DONE;
            case FAILED -> FinishedState.FAILED;
            default -> FinishedState.DROPPED;
        };
        List<FinishedLine> sorted = inner.stream().sorted(Comparator.comparing(FinishedLine::finishedAt)).toList();
        String title = storedTitle(card);
        String result = state == FinishedState.DONE ? results.get(card.key()) : null;
        Long root = roots.get(card.anchorExecutionId());
        // 결과 문장도 없는 카드만 원래 부탁으로 이름을 보충한다. 실패한 동작 자체를 제목으로 쓰지 않는다.
        if (title == null && result == null && root != null) {
            title = turns.getOrDefault(root, WriteTurn.NONE).ask();
        }
        ChatPlace chat = null;
        ConversationFact conversation = conversations.get(card.conversationId());
        if (conversation != null && conversation.liveRoom() && (card.answerExecutionId() != null || card.anchorMessageId() != null)) {
            chat = new ChatPlace(conversation.publicId(), card.answerExecutionId(),
                card.answerExecutionId() == null ? card.anchorMessageId() : null, card.key());
        }
        return item(card.key(), FinishedKind.TASK, state, card.finishedAt(), title, card,
            FinishedDetails.task(result, state == FinishedState.FAILED ? card.errorCode() : null, sorted), chat);
    }


    /** 맡길 때 저장한 이름이다. 작업 보드의 대기와 진행 중 열과 같은 칸을 읽는다(todo-screen 스펙 DECISION26). */
    static String storedTitle(FinishedTaskCard card) {
        String title = card.view().title();
        if (title != null && !title.isBlank()) {
            return title;
        }
        String workTitle = card.view().workTitle();
        return workTitle == null || workTitle.isBlank() ? null : workTitle;
    }


    private FinishedItem followUp(ClosedFollowUp followUp) {
        FinishedState state = followUp.status() == FollowUpStatus.DONE ? FinishedState.DONE : FinishedState.DROPPED;
        return item("follow-up:" + followUp.publicId(), FinishedKind.FOLLOW_UP, state, followUp.closedAt(), followUp.title(), null,
            FinishedDetails.followUp(followUp.dueAt()), place(conversations.get(followUp.conversationId()), followUp.proposedByExecutionId()));
    }


    private FinishedItem approval(FinishedApproval approval) {
        FinishedState state = stateOf(approval);
        String notice = state != FinishedState.UNKNOWN ? null
            : approval.contentDraft() ? FinishedDetails.CONTENT_DRAFT_NOTICE : FinishedDetails.ACTION_NOTICE;
        return item("approval:" + approval.publicId(), FinishedKind.APPROVAL, state, approval.endedAt(), approval.title(), null,
            FinishedDetails.approval(approval.pluginName(), notice, refusalOf(approval), List.of()),
            place(conversations.get(approval.conversationId()), approval.originExecutionId()));
    }


    /**
     * 같은 답, 같은 플러그인, 같은 도구의 승인 둘 이상이다(todo-screen 스펙 DECISION22). 열쇠는 묶음에서 가장 먼저 만든 줄(가장 작은 번호)의 공개 번호라
     * 보드의 대기 묶음과 같다(work-tree 설계 「작업 하나의 모양」).
     */
    private FinishedItem approvals(List<FinishedApproval> group) {
        FinishedApproval first = group.stream().min(Comparator.comparing(FinishedApproval::rowId)).orElseThrow();
        FinishedState state = worst(group.stream().map(FinishedItems::stateOf).toList());
        Instant finishedAt = group.stream().map(FinishedApproval::endedAt).max(Comparator.naturalOrder()).orElseThrow();
        List<FinishedMember> members = group.stream()
            .map(approval -> new FinishedMember(approval.publicId(), stateView(stateOf(approval)), approval.label()))
            .toList();
        return item("approvals:" + first.publicId(), FinishedKind.APPROVAL, state, finishedAt, first.title(), null,
            FinishedDetails.approval(first.pluginName(), state == FinishedState.UNKNOWN ? FinishedDetails.ACTION_NOTICE : null,
                refusalOf(first), members),
            place(conversations.get(first.conversationId()), first.originExecutionId()));
    }


    /** 같은 부탁에서 한 쓰기들이다. 결과가 찬 순서로 받되 재시도는 나중에 만든 루트 실행 번호로 고른다. 열쇠는 가장 먼저 끝난 줄의 공개 번호다. */
    private FinishedItem agent(List<SettledWorkLog> group) {
        SettledWorkLog first = group.getFirst();
        Long latestRoot = group.stream().map(this::rootOf).max(Comparator.naturalOrder()).orElseThrow();
        List<SettledWorkLog> latest = group.stream().filter(write -> latestRoot.equals(rootOf(write))).toList();
        SettledWorkLog last = latest.getLast();
        WriteTurn turn = turnOf(last);
        FinishedState state = retryState(group, latest, latestRoot, turn);
        String title = turn.sentence();
        if (title == null || group.size() != latest.size() && state != FinishedState.DONE && turn.ask() != null) {
            title = turn.ask();
        }
        return item((group.size() == 1 ? "log:" : "logs:") + first.publicId(), FinishedKind.AGENT,
            state, group.getLast().resultAt(), title, null,
            FinishedDetails.agent(turn.ask(), group.stream().map(FinishedItems::line).toList()),
            place(conversationsByPublicId.get(last.conversationPublicId()), last.executionId()));
    }


    /**
     * 한 실행 안에서는 가장 나쁜 상태를 보존한다. 같은 질문의 재시도가 답까지 성공했고 이전 실패와 같은 종류·대상·동작의 성공 줄이 그 수만큼 있을 때만
     * 이전 실패를 최종 상태에서 뺀다. 결과 모름은 효과를 확인하지 못했으므로 보존한다. 안 줄은 그대로 둔다.
     */
    private FinishedState retryState(List<SettledWorkLog> group, List<SettledWorkLog> latest, Long latestRoot, WriteTurn turn) {
        FinishedState all = worst(group.stream().map(FinishedItems::stateOf).toList());
        if (group.size() == latest.size()) {
            return all;
        }
        if (!turn.succeeded() || turn.sentence() == null) {
            return all == FinishedState.DONE ? FinishedState.UNKNOWN : all;
        }
        if (worst(latest.stream().map(FinishedItems::stateOf).toList()) != FinishedState.DONE || !coveredFailures(group, latest, latestRoot)) {
            return all;
        }
        return group.stream().anyMatch(write -> stateOf(write) == FinishedState.UNKNOWN) ? FinishedState.UNKNOWN : FinishedState.DONE;
    }


    /** 같은 이름의 동작을 여러 번 실패했다면 성공 수도 그만큼 있어야 한다. 다른 대상과 동작의 실패는 지우지 않는다. */
    private boolean coveredFailures(List<SettledWorkLog> group, List<SettledWorkLog> latest, Long latestRoot) {
        Map<WriteEffect, Integer> done = new HashMap<>();
        latest.forEach(write -> done.merge(WriteEffect.of(write), 1, Integer::sum));
        for (SettledWorkLog write : group) {
            if (!latestRoot.equals(rootOf(write)) && stateOf(write) == FinishedState.FAILED
                && done.merge(WriteEffect.of(write), -1, Integer::sum) < 0) {
                return false;
            }
        }
        return true;
    }


    /** 감사 줄의 요약에서 비교할 수 있는 동작의 종류와 대상이다. */
    private record WriteEffect(WorkLogKind kind, String target, String summary) {

        private static WriteEffect of(SettledWorkLog write) {
            return new WriteEffect(write.kind(), write.target(), write.summary());
        }
    }


    /**
     * 같은 부탁의 재시도는 질문 메시지 번호로, 질문이 없으면 트리 루트 번호로 묶는다. 날을 함께 보아 읽는 범위가 달라져도 같은 줄이 같은 열쇠를 갖는다.
     */
    private List<List<SettledWorkLog>> turnGroups(List<SettledWorkLog> writes) {
        Map<String, List<SettledWorkLog>> grouped = new LinkedHashMap<>();
        writes.stream().sorted(Comparator.comparing(SettledWorkLog::resultAt).thenComparing(SettledWorkLog::publicId)).forEach(write -> {
            Long question = turnOf(write).questionMessageId();
            String request = question == null ? "root:" + roots.get(write.executionId()) : "question:" + question;
            String key = request + ":" + LocalDate.ofInstant(write.resultAt(), zone);
            grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(write);
        });
        return List.copyOf(grouped.values());
    }


    private WriteTurn turnOf(SettledWorkLog write) {
        Long root = rootOf(write);
        return root == null ? WriteTurn.NONE : turns.getOrDefault(root, WriteTurn.NONE);
    }


    private Long rootOf(SettledWorkLog write) {
        return write.executionId() == null ? null : roots.get(write.executionId());
    }


    /** 쓰기 한 건의 줄이다. */
    private static FinishedLine line(SettledWorkLog write) {
        return new FinishedLine(kindOf(FinishedKind.AGENT), WriteAction.of(write.target(), write.summary()), write.target(),
            stateView(stateOf(write)), write.resultAt());
    }


    private static FinishedState stateOf(SettledWorkLog write) {
        return FinishedState.valueOf(write.result().name());
    }


    /** 묶음의 상태다. 실패와 결과 모름이 끝남에 가려지지 않게 한다. */
    private static FinishedState worst(List<FinishedState> states) {
        return Stream.of(FinishedState.FAILED, FinishedState.UNKNOWN, FinishedState.DROPPED).filter(states::contains).findFirst()
            .orElse(FinishedState.DONE);
    }


    /** 끝난 순으로 받은 승인을 묶는다. 묶는 규칙은 작업 보드의 대기 묶음과 같은 {@link ApprovalGroupKey} 다. */
    private List<List<FinishedApproval>> groups(List<FinishedApproval> approvals) {
        Map<String, List<FinishedApproval>> grouped = new LinkedHashMap<>();
        for (FinishedApproval approval : approvals) {
            String key = ApprovalGroupKey.of(approval.publicId(), roots.getOrDefault(approval.originExecutionId(), approval.originExecutionId()),
                approval.connectorId(), approval.toolName(), approval.risk(), approval.contentDraft(), outcomeOf(approval));
            grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(approval);
        }
        return List.copyOf(grouped.values());
    }


    /** 그 실행의 대화가 지우지 않은 기본 대화일 때만 그 답(트리 루트)으로 간다. */
    private ChatPlace place(ConversationFact conversation, Long executionId) {
        Long root = executionId == null ? null : roots.get(executionId);
        if (conversation == null || !conversation.liveRoom() || root == null) {
            return null;
        }
        return new ChatPlace(conversation.publicId(), root, null, null);
    }


    private FinishedItem item(String key, FinishedKind kind, FinishedState state, Instant finishedAt, String title, FinishedTaskCard card,
        FinishedDetail detail, ChatPlace chat) {
        List<MessageFile> attached = List.of();
        if (card != null) {
            List<MessageFile> found = files.get(card.key());
            attached = found == null ? List.of() : found;
        }
        return new FinishedItem(key, kindOf(kind), stateView(state), finishedAt, LocalDate.ofInstant(finishedAt, zone), title,
            card == null ? null : label(card.agent()), detail, chat, attached);
    }


    private static FinishedKindView kindOf(FinishedKind kind) {
        return FinishedKindView.valueOf(kind.name());
    }


    private static FinishedStateView stateView(FinishedState state) {
        return FinishedStateView.valueOf(state.name());
    }


    /** 화면 이름표다. 지운 에이전트는 칸이 비어 있는 객체로 남고, 맡긴 일이 아니면 null 이다. */
    private static AgentLabelView label(AgentLabel agent) {
        return agent == null ? null : new AgentLabelView(agent.code(), agent.name(), agent.icon(), agent.color());
    }


    /**
     * 승인 줄의 상태 표시다. 사람이 그만뒀거나 기한이 지났거나 맡긴 일을 그만둬 닫힌 줄은 그만둠, 실행하지 못한 줄은 실패다(work-tree 설계 「끝난 승인 줄의
     * 자리」).
     */
    private static FinishedState stateOf(FinishedApproval approval) {
        if (ConnectorAction.unexecuted(approval.status(), approval.errorCode())) {
            return FinishedState.FAILED;
        }
        return switch (approval.status()) {
            case SUCCEEDED -> FinishedState.DONE;
            case FAILED -> FinishedState.FAILED;
            case REJECTED, EXPIRED -> FinishedState.DROPPED;
            default -> FinishedState.UNKNOWN;
        };
    }


    /** 묶음을 나누는 결과 갈래다. 실행한 줄, 그만둔 줄, 실행하지 못한 줄이고, 실행하지 못한 줄은 까닭 코드마다 나눈다. */
    private static String outcomeOf(FinishedApproval approval) {
        if (approval.executed()) {
            return ApprovalGroupKey.EXECUTED;
        }
        String unexecuted = ApprovalGroupKey.unexecuted(approval.status(), approval.errorCode());
        return unexecuted != null ? unexecuted : ApprovalGroupKey.DROPPED;
    }


    /** 실행하지 못한 줄의 까닭 코드다. 화면이 까닭 글로 바꾼다. 그 밖은 null 이다. */
    private static String refusalOf(FinishedApproval approval) {
        return ConnectorAction.unexecuted(approval.status(), approval.errorCode()) ? approval.errorCode() : null;
    }
}
