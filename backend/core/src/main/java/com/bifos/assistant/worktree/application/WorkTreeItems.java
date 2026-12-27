package com.bifos.assistant.worktree.application;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.reply.application.dto.OpenAsk;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Question;
import com.bifos.assistant.connector.action.domain.ApprovalGroupKey;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.approval.application.dto.WaitingApproval;
import com.bifos.assistant.connector.handoff.application.dto.FinishedTaskCard;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardRow;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardProgress;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.WorkAskView;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.shared.contract.agent.WorkTreeColumnView;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.agent.WorkTreeKindView;
import com.bifos.assistant.shared.contract.agent.WorkTreeNow;
import com.bifos.assistant.shared.contract.agent.WorkTreeStep;
import com.bifos.assistant.shared.contract.agent.WorkTreeStepKindView;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import com.bifos.assistant.shared.contract.agent.WorkTreeWaitView;
import com.bifos.assistant.shared.contract.common.BrowserWaitReasonView;
import com.bifos.assistant.shared.contract.common.BrowserWaitView;
import com.bifos.assistant.shared.contract.common.ChatPlace;
import com.bifos.assistant.shared.contract.common.TaskCardProgressView;
import com.bifos.assistant.shared.contract.common.AgentLabelView;
import com.bifos.assistant.shared.contract.common.ConnectorToolNameView;
import com.bifos.assistant.usage.execution.application.dto.ConnectorToolName;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 원본 기록을 작업 보드의 대기와 진행 중 작업으로 바꾼다. 규칙은 docs/features/agent/work-tree/design.md 의 「작업이 되는 것과 열」, 「대기와 완료의 경계」,
 * 「지금 단계」, 「단계 목록」, 「바뀐 시각」 이 갖는다. 한 번의 응답을 만들 때마다 새로 만든다.
 *
 * <ul>
 * <li>사람이 있는 맡긴 일 카드에 묶인 승인과 넘기기는 그 카드에만 들고 따로 작업이 되지 않는다. 사람이 없는 카드(예약 작업이 맡긴 일)의 줄은 따로 작업이다.
 * <li>승인은 완료한 일의 승인 묶음과 같은 열쇠({@link ApprovalGroupKey})로 묶어, 대기에서 완료로 옮겨 가도 같은 갈래에 든다.
 * <li>지운 대화의 작업은 뺀다. 기본 대화 밖의 살아 있는 대화는 「대화에서 보기」 없이 {@code elsewhere} 다.
 * </ul>
 */
final class WorkTreeItems {
    /** 사람이 답할 차례인 승인 상태다. 결과 모름과 실행하지 못한 줄은 입구가 확인하지 않은 줄만 준다. */
    private static final String ACTION = "action:";
    private static final String ASK = "ask:";
    private static final String QUESTION = "question:";
    private static final Set<ActionStatus> WAITING_STATUSES = Set.of(ActionStatus.PENDING, ActionStatus.WAITING, ActionStatus.UNKNOWN,
        ActionStatus.REJECTED);

    private final Map<Long, Long> roots;
    private final Set<Long> attendedRoots;
    private final Map<Long, ConversationFact> conversations;
    private final ConversationFact room;
    private final Map<UUID, WaitingApproval> cardRows;
    /** 대기 항목 열쇠마다 그 항목이 담는 멈춤 열쇠와 가장 이른 멈춤 시각이다. 보드의 이어 하기 열쇠를 묻는 데 쓴다. */
    private final Map<String, Stops> stops = new LinkedHashMap<>();


    /**
     * 대기 항목 하나가 담는 멈춤이다(docs/features/agent/task-catalog/design.md 의 「보드 대기 카드의 이어 하기(PR7)」 표).
     *
     * @param keys 멈춤 열쇠(action:, ask:, question:)
     * @param at 가장 이른 멈춤 시각. 모르면 null 이다
     */
    record Stops(Set<String> keys, Instant at) {

        Stops {
            keys = Set.copyOf(keys);
        }
    }


    /**
     * @param roots 실행 번호마다 트리 루트 번호
     * @param attendedRoots 사람이 있는 루트 번호
     * @param conversations 대화 번호마다 종류와 지운 여부
     * @param room 기본 대화. 없으면 null
     * @param cardRows 맡긴 일 카드에 묶인 줄의 제목과 플러그인 이름. 공개 번호로 찾는다
     */
    WorkTreeItems(Map<Long, Long> roots, Set<Long> attendedRoots, Map<Long, ConversationFact> conversations, ConversationFact room,
        Map<UUID, WaitingApproval> cardRows) {
        // 대화 없는 줄은 null 열쇠로 찾는다. 불변 맵은 null 열쇠를 받지 않아 옮겨 담는다.
        this.roots = new HashMap<>(roots);
        this.attendedRoots = attendedRoots;
        this.conversations = new HashMap<>(conversations);
        this.room = room;
        this.cardRows = cardRows;
    }


    /** {@link #build} 가 만든 대기 항목마다의 멈춤이다. build 뒤에 읽는다. */
    Map<String, Stops> stops() {
        return Map.copyOf(stops);
    }


    WorkTreeView build(List<FinishedTaskCard> cards, List<WaitingApproval> waiting, List<FollowUpSnapshot> followUps, List<OpenAsk> asks) {
        List<WorkTreeItem> items = new ArrayList<>();
        Set<UUID> bound = new HashSet<>();
        for (FinishedTaskCard card : cards) {
            if (!attended(card)) {
                continue;
            }
            card.rows().forEach(row -> bound.add(row.publicId()));
            WorkTreeColumnView column = columnOf(card);
            ConversationFact conversation = conversations.get(card.conversationId());
            if (column != null && conversation != null && !conversation.deleted()) {
                items.add(task(card, column, conversation));
            }
        }
        Map<String, List<WaitingApproval>> groups = new LinkedHashMap<>();
        for (WaitingApproval row : waiting) {
            ConversationFact conversation = conversations.get(row.conversationId());
            if (bound.contains(row.publicId()) || conversation == null || conversation.deleted()) {
                continue;
            }
            if (!row.approval()) {
                items.add(handoff(row, conversation));
                continue;
            }
            String unexecuted = ApprovalGroupKey.unexecuted(row.status(), row.errorCode());
            String key = ApprovalGroupKey.of(row.publicId(), roots.getOrDefault(row.originExecutionId(), row.originExecutionId()),
                row.connectorId(), row.toolName(), row.risk(), row.contentDraft(), unexecuted != null ? unexecuted : ApprovalGroupKey.OPEN);
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
        }
        groups.values().forEach(group -> items.add(approval(group)));
        followUps.forEach(followUp -> items.add(followUp(followUp)));
        asks.forEach(ask -> items.add(ask(ask)));

        List<WorkTreeItem> waitingItems = items.stream()
            .filter(item -> item.column() == WorkTreeColumnView.WAITING)
            .sorted(WorkTreeItems::waitingOrder)
            .toList();
        List<WorkTreeItem> running = items.stream()
            .filter(item -> item.column() == WorkTreeColumnView.RUNNING)
            .sorted(Comparator.comparing(WorkTreeItem::changedAt, Comparator.nullsLast(Comparator.<Instant>reverseOrder()))
                .thenComparing(WorkTreeItem::key))
            .toList();
        return new WorkTreeView(waitingItems, running);
    }


    /**
     * 대기 열 순서다. 사람이 답해야 멈춘 작업을 바뀐 시각 최근 것부터, 그 뒤 할 일을 기한 이른 것부터(기한 없는 것은 뒤)다(work-tree 설계 DECISION12).
     */
    private static int waitingOrder(WorkTreeItem left, WorkTreeItem right) {
        boolean leftFollowUp = left.kind() == WorkTreeKindView.FOLLOW_UP;
        boolean rightFollowUp = right.kind() == WorkTreeKindView.FOLLOW_UP;
        if (leftFollowUp != rightFollowUp) {
            return leftFollowUp ? 1 : -1;
        }
        Comparator<WorkTreeItem> order = leftFollowUp
            ? Comparator.comparing((WorkTreeItem item) -> item.now().dueAt(), Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(WorkTreeItem::changedAt, Comparator.nullsLast(Comparator.reverseOrder()))
            : Comparator.comparing(WorkTreeItem::changedAt, Comparator.nullsLast(Comparator.<Instant>reverseOrder()));
        return order.thenComparing(WorkTreeItem::key).compare(left, right);
    }


    /**
     * 카드의 열이다. 확인 필요는 대기, 진행 중은 진행 중이다. 끝남이나 실패인데 확인하지 않은 실행하지 못한 승인이 남았으면 사람 차례라 대기다. 그 밖은 작업이
     * 아니어서 null 이다.
     */
    private static WorkTreeColumnView columnOf(FinishedTaskCard card) {
        return switch (card.state()) {
            case NEEDS_ACTION -> WorkTreeColumnView.WAITING;
            case RUNNING -> WorkTreeColumnView.RUNNING;
            case SUCCEEDED, FAILED -> card.pendingRefusal() ? WorkTreeColumnView.WAITING : null;
            default -> null;
        };
    }


    /** 사람이 있는 카드인가. 완료한 일의 판정과 같다. 트리 루트가 사람이 있는 실행이고 점검 대화가 아니어야 한다. */
    private boolean attended(FinishedTaskCard card) {
        Long root = card.anchorExecutionId() == null ? null : roots.get(card.anchorExecutionId());
        ConversationFact conversation = conversations.get(card.conversationId());
        return root != null && attendedRoots.contains(root) && (conversation == null || !conversation.check());
    }


    private WorkTreeItem task(FinishedTaskCard card, WorkTreeColumnView column, ConversationFact conversation) {
        TaskCardView view = card.view();
        boolean ended = card.state() == TaskCardState.SUCCEEDED || card.state() == TaskCardState.FAILED;
        boolean work = view.workId() != null;
        List<WorkTreeStep> steps = work ? subtaskSteps(card) : rowSteps(card);
        String title = view.title() != null ? view.title() : view.workTitle();
        ChatPlace chat = null;
        if (conversation.liveRoom() && (view.answerExecutionId() != null || view.anchorMessageId() != null)) {
            chat = new ChatPlace(conversation.publicId(), view.answerExecutionId(),
                view.answerExecutionId() == null ? view.anchorMessageId() : null, card.key());
        }
        Instant changedAt = card.changedAt() != null ? card.changedAt() : view.startedAt();
        if (column == WorkTreeColumnView.WAITING) {
            Set<String> keys = new HashSet<>();
            card.rows().forEach(row -> keys.add(ACTION + row.publicId()));
            card.executionIds().forEach(id -> keys.add(QUESTION + id));
            // 카드의 줄에는 만든 때가 없고 질문 시각도 없어 카드에서 가장 이른 시작 때를 쓴다(설계 PR7 1번)
            stops.put(card.key(), new Stops(keys, card.startedAt() != null ? card.startedAt() : changedAt));
        }
        return new WorkTreeItem(card.key(), WorkTreeKindView.TASK, column, title, label(view.agent()), changedAt,
            taskNow(card, column, ended), steps,
            chat, elsewhere(conversation), ended, List.of(), null);
    }


    /** 맡긴 일 카드의 지금 단계다. 대기면 무엇을 기다리는지, 진행 중이면 진행 한 줄이다. */
    private WorkTreeNow taskNow(FinishedTaskCard card, WorkTreeColumnView column, boolean ended) {
        TaskCardView view = card.view();
        Integer done = null;
        Integer total = null;
        if (view.subtasks().size() > 1) {
            total = view.subtasks().size();
            done = (int)view.subtasks().stream().filter(line -> !line.state().open() || line.loginExpiredSubtaskId() != null).count();
        }
        if (column == WorkTreeColumnView.RUNNING) {
            return new WorkTreeNow(null, null, null, progress(view.progress()), done, total, null, null, false, loginExpiredSubtask(view));
        }
        if (ended) {
            TaskCardRow refused = card.rows().stream().filter(TaskCardRow::pendingRefusal).findFirst().orElseThrow();
            return new WorkTreeNow(WorkTreeWaitView.APPROVAL, null, rowTitle(refused.publicId()), null, done, total, null, refused.errorCode(),
                retryable(refused), loginExpiredSubtask(view));
        }
        String waitingLine = view.subtasks().stream()
            .filter(line -> line.state() == SubtaskLineState.NEEDS_ACTION)
            .map(SubtaskLineView::name)
            .findFirst()
            .orElse(null);
        TaskCardRow handoff = card.rows().stream().filter(row -> row.need() != null && row.handoffClosedAt() == null).findFirst().orElse(null);
        if (handoff != null) {
            WaitingApproval info = cardRows.get(handoff.publicId());
            return new WorkTreeNow(WorkTreeWaitView.HANDOFF, handoff.need().wire(),
                waitingLine != null ? waitingLine : info == null ? null : info.pluginName(), null, done, total, null, null, false,
                loginExpiredSubtask(view));
        }
        TaskCardRow approval = card.rows().stream()
            .filter(row -> row.status() == ActionStatus.PENDING || row.status() == ActionStatus.UNKNOWN && row.acknowledgedAt() == null)
            .findFirst()
            .orElse(null);
        if (approval != null) {
            return new WorkTreeNow(WorkTreeWaitView.APPROVAL, null, waitingLine != null ? waitingLine : rowTitle(approval.publicId()), null, done,
                total, null, null, false, loginExpiredSubtask(view));
        }
        String question = openAsks(view).stream().findFirst().map(ask -> ask.questions().getFirst().text()).orElse(null);
        return new WorkTreeNow(WorkTreeWaitView.ASK, null, waitingLine != null ? waitingLine : question, null, done, total, null, null, false,
            loginExpiredSubtask(view));
    }


    /** 로그인 만료가 원인인 줄은 보드에서도 같은 원인을 보여 준다. */
    private static Long loginExpiredSubtask(TaskCardView view) {
        return view.subtasks().stream().map(SubtaskLineView::loginExpiredSubtaskId).filter(Objects::nonNull).findFirst().orElse(null);
    }


    /** 카드와 하위 작업 줄의 답하지 않은 질문이다. 올린 순서다. */
    private static List<WorkAskView> openAsks(TaskCardView view) {
        List<WorkAskView> found = new ArrayList<>(view.asks());
        view.subtasks().forEach(line -> line.asks().stream().filter(ask -> !found.contains(ask)).forEach(found::add));
        return found.stream()
            .filter(ask -> ask.state() == AskState.OPEN && !ask.questions().isEmpty())
            .sorted(Comparator.comparing(WorkAskView::askedAt, Comparator.nullsLast(Comparator.naturalOrder())))
            .toList();
    }


    /** 맡긴 일 카드의 단계다. 카드 안의 승인과 넘기기 줄을 시각 순으로 둔다. */
    private List<WorkTreeStep> rowSteps(FinishedTaskCard card) {
        boolean running = card.state() == TaskCardState.RUNNING;
        return card.rows().stream()
            .map(row -> {
                if (row.status() == null) {
                    WaitingApproval info = cardRows.get(row.publicId());
                    return new WorkTreeStep(WorkTreeStepKindView.HANDOFF, info == null ? null : info.pluginName(), null,
                        row.handoffClosedAt() == null ? "OPEN" : "CLOSED", row.need() == null ? null : row.need().wire(), null,
                        row.publicId(), null, false, null, false);
                }
                // 확인한 줄은 실패로 두지 않는다. 큰 작업의 하위 작업 줄과 같은 규칙이다.
                String refusal = row.pendingRefusal() ? row.errorCode() : null;
                return new WorkTreeStep(WorkTreeStepKindView.APPROVAL, rowTitle(row.publicId()), null, row.status().name(), null, null,
                    row.publicId(), refusal, retryable(row) && !running, null, false);
            })
            .toList();
    }


    /**
     * 큰 작업의 단계다. 하위 작업 줄마다 이름, 맡은 에이전트, 상태, 마지막 보고 한 줄, 첫 질문이다. 그 줄의 확인하지 않은 실행하지 못한 승인은 그 줄에 실패로 든다. 그
     * 하위 작업이 아직 돌면 다시 시도가 없다(work-tree 설계 「맡긴 일 카드 안의 실행하지 못한 승인」).
     */
    private List<WorkTreeStep> subtaskSteps(FinishedTaskCard card) {
        List<WorkTreeStep> steps = new ArrayList<>();
        for (SubtaskLineView line : card.view().subtasks()) {
            TaskCardRow refused = card.rows().stream()
                .filter(row -> line.subtaskId().equals(row.subtaskId()) && row.pendingRefusal())
                .findFirst()
                .orElse(null);
            WorkAskView ask = line.asks().stream().filter(it -> !it.questions().isEmpty()).findFirst().orElse(null);
            steps.add(new WorkTreeStep(WorkTreeStepKindView.SUBTASK, line.name(), line.report() == null ? null : line.report().summary(),
                line.state() == null ? null : line.state().name(), null, label(line.agent()), refused == null ? null : refused.publicId(),
                refused == null ? null : refused.errorCode(), refused != null && retryable(refused) && !line.state().open(),
                ask == null ? null : ask.questions().getFirst().text(), ask != null && ask.state() == AskState.ANSWERED));
        }
        return steps;
    }


    /** 확인하지 않은 실행하지 못한 승인이고 정책이 막은 것이 아니다. 정책이 막은 것은 다시 시도하지 않는다(스펙 DECISION17). */
    private static boolean retryable(TaskCardRow row) {
        return row.pendingRefusal() && !ConnectorAction.POLICY_DENIED.equals(row.errorCode());
    }


    private String rowTitle(UUID publicId) {
        WaitingApproval info = cardRows.get(publicId);
        return info == null ? null : info.title();
    }


    /**
     * 승인 묶음이다. 묶음 안에 대기 줄이 하나라도 있으면 대기, 모두 실행 중이면 진행 중이다. 열쇠는 혼자면 {@code approval:}, 둘 이상이면 가장 먼저 만든 줄의
     * {@code approvals:} 다.
     */
    private WorkTreeItem approval(List<WaitingApproval> group) {
        WaitingApproval first = group.stream().min(Comparator.comparing(WaitingApproval::rowId)).orElseThrow();
        boolean waiting = group.stream().anyMatch(row -> row.openHandoff() || WAITING_STATUSES.contains(row.status()) && !startingSave(row));
        Instant changedAt = group.stream()
            .flatMap(row -> Stream.of(row.createdAt(), row.executedAt()))
            .filter(Objects::nonNull)
            .max(Comparator.naturalOrder())
            .orElse(null);
        WorkTreeNow now = null;
        if (waiting) {
            WaitingApproval handoff = group.stream().filter(WaitingApproval::openHandoff).findFirst().orElse(null);
            String refusal = group.stream().allMatch(row -> ConnectorAction.unexecuted(row.status(), row.errorCode())) ? first.errorCode() : null;
            now = handoff != null
                ? new WorkTreeNow(WorkTreeWaitView.HANDOFF, handoff.need().wire(), handoff.pluginName(), null, null, null, null, null, false, null)
                : new WorkTreeNow(WorkTreeWaitView.APPROVAL, null, first.title(), null, null, null, null, refusal,
                    refusal != null && !ConnectorAction.POLICY_DENIED.equals(refusal), null);
        } else {
            now = new WorkTreeNow(null, null, first.title(), null, null, null, null, null, false, null);
        }
        List<WorkTreeStep> steps = group.size() < 2 ? List.of() : group.stream()
            .sorted(Comparator.comparing(WaitingApproval::rowId))
            .map(row -> {
                String refusal = ConnectorAction.unexecuted(row.status(), row.errorCode()) ? row.errorCode() : null;
                return new WorkTreeStep(WorkTreeStepKindView.APPROVAL, row.label(), null, row.status().name(), null, null, row.publicId(), refusal,
                    refusal != null && !ConnectorAction.POLICY_DENIED.equals(refusal), null, false);
            })
            .toList();
        String key = group.size() == 1 ? "approval:" + first.publicId() : "approvals:" + first.publicId();
        if (waiting) {
            stops.put(key, new Stops(group.stream().map(row -> ACTION + row.publicId()).collect(Collectors.toSet()),
                group.stream().map(WorkTreeItems::stoppedAt).min(Comparator.naturalOrder()).orElse(null)));
        }
        ConversationFact conversation = conversations.get(first.conversationId());
        return new WorkTreeItem(key, WorkTreeKindView.APPROVAL, waiting ? WorkTreeColumnView.WAITING : WorkTreeColumnView.RUNNING, first.title(), null,
            changedAt, now, steps, place(conversation, first.originExecutionId()), elsewhere(conversation), false, List.of(), null);
    }


    /** 시작 전의 원고 저장 줄이다. 승인 없이 시작하고 브라우저 차례만 기다리므로 사람이 답할 일이 아니다(ADR-20261203 / money-only-approval). */
    private static boolean startingSave(WaitingApproval row) {
        return row.contentDraft() && row.status() == ActionStatus.PENDING;
    }


    /** 승인과 넘기기 줄이 멈춘 때다. 만든 때와 넘기기를 연 때 가운데 이른 쪽이다. */
    private static Instant stoppedAt(WaitingApproval row) {
        return row.handoffAt() != null && row.handoffAt().isBefore(row.createdAt()) ? row.handoffAt() : row.createdAt();
    }


    /** 승인 상태가 없는 넘기기 줄이다. 로그인 카드도 이 줄이다. 제목은 플러그인 이름이고 단계는 {@code now.need} 가 갖는다. */
    private WorkTreeItem handoff(WaitingApproval row, ConversationFact conversation) {
        stops.put("handoff:" + row.publicId(), new Stops(Set.of(ACTION + row.publicId()), stoppedAt(row)));
        return new WorkTreeItem("handoff:" + row.publicId(), WorkTreeKindView.HANDOFF, WorkTreeColumnView.WAITING, row.pluginName(), null,
            row.handoffAt(), new WorkTreeNow(WorkTreeWaitView.HANDOFF, row.need().wire(), row.pluginName(), null, null, null, null, null, false, null),
            List.of(), place(conversation, row.originExecutionId()), elsewhere(conversation), false, List.of(), null);
    }


    private WorkTreeItem followUp(FollowUpSnapshot followUp) {
        return new WorkTreeItem("follow-up:" + followUp.publicId(), WorkTreeKindView.FOLLOW_UP, WorkTreeColumnView.WAITING, followUp.title(), null,
            followUp.updatedAt(), new WorkTreeNow(WorkTreeWaitView.FOLLOW_UP, null, null, null, null, null, followUp.dueAt(), null, false, null), List.of(),
            place(conversations.get(followUp.conversationId()), followUp.proposedByExecutionId()), false, false, List.of(), null);
    }


    /** 기본 대화의 답 하나에 든 답하지 않은 선택 카드다. 제목은 첫 질문의 글이고, 단계는 질문마다 이름표와 글이다. */
    private WorkTreeItem ask(OpenAsk ask) {
        String title = ask.questions().isEmpty() ? ask.place() : ask.questions().getFirst().text();
        List<WorkTreeStep> steps = ask.questions().stream()
            .map((Question question) -> new WorkTreeStep(WorkTreeStepKindView.QUESTION, question.header(), question.text(), null, null, null, null,
                null, false, null, false))
            .toList();
        stops.put("ask:" + ask.messageId(), new Stops(Set.of(ASK + ask.messageId()), ask.createdAt()));
        return new WorkTreeItem("ask:" + ask.messageId(), WorkTreeKindView.ASK, WorkTreeColumnView.WAITING, title, null, ask.createdAt(),
            new WorkTreeNow(WorkTreeWaitView.ASK, null, title, null, null, null, null, null, false, null), steps, place(room, ask.executionId()), false, false,
            List.of(), null);
    }


    /** 그 실행의 대화가 지우지 않은 기본 대화일 때만 그 답(트리 루트)으로 간다. 완료한 일과 같은 규칙이다. */
    private ChatPlace place(ConversationFact conversation, Long executionId) {
        Long root = executionId == null ? null : roots.get(executionId);
        if (conversation == null || !conversation.liveRoom() || root == null) {
            return null;
        }
        return new ChatPlace(conversation.publicId(), root, null, null);
    }


    /** 기본 대화가 아닌 살아 있는 대화인가. */
    private static boolean elsewhere(ConversationFact conversation) {
        return conversation != null && !conversation.deleted() && conversation.purpose() != ConversationPurpose.ROOM;
    }


    /** 화면 이름표다. 지운 에이전트는 칸이 비어 있는 객체로 남고, 맡은 에이전트가 없으면 null 이다. */
    private static AgentLabelView label(AgentLabel agent) {
        return agent == null ? null : new AgentLabelView(agent.code(), agent.name(), agent.icon(), agent.color());
    }


    /** 진행 글이다. 손글씨 카드의 진행을 계약 record 로 옮긴다. 없으면 null 이다. */
    private static TaskCardProgressView progress(TaskCardProgress source) {
        if (source == null) {
            return null;
        }
        return new TaskCardProgressView(source.text(), source.toolName(), connector(source.connector()), wait(source.browserWait()));
    }


    private static ConnectorToolNameView connector(ConnectorToolName source) {
        return source == null ? null : new ConnectorToolNameView(source.service(), source.title(), source.connectorId());
    }


    private static BrowserWaitView wait(TaskCardProgress.BrowserWait source) {
        return source == null ? null : new BrowserWaitView(BrowserWaitReasonView.valueOf(source.reason()), source.ahead(), source.conversationId());
    }
}
