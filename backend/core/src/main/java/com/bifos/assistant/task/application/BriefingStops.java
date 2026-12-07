package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.reply.application.OpenAsks;
import com.bifos.assistant.chat.reply.application.dto.OpenAsk;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.turn.application.OwnConversations;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardBundle;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.WorkAskView;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.orchestration.application.dto.AskClosedReason;
import com.bifos.assistant.orchestration.application.dto.AskState;
import com.bifos.assistant.orchestration.domain.AskContent;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.dto.Revisit;
import com.bifos.assistant.task.application.dto.RevisitState;
import com.bifos.assistant.task.infra.BriefingStopQueries;
import com.bifos.assistant.task.infra.StopActionRow;
import com.bifos.assistant.task.infra.ToolStartRow;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 한 사용자의 멈춘 일을 모으고 일 하나로 묶고 이미 짚은 것을 뺀다(docs/features/proactive/resume-yesterday/design.md 의 「멈춘 일 모으기」, 「일
 * 하나로 묶기」).
 *
 * <p>멈춤은 사람을 기다리는 카드 하나다. 승인과 넘기기 줄, 일하던 답의 답하지 않은 선택 카드, 맡은 에이전트의 열린 질문이다. 카드에 든 멈춤은 화면의 카드 묶음을
 * 그대로 쓴다. 읽기는 읽기 전용 트랜잭션 하나에서 하고, 넘기기 사이트 이름은 CDP 를 부를 수 있어 그 뒤 트랜잭션 밖에서 읽는다.
 *
 * <p>모을 때 후보마다 넣었는지와 뺀 까닭의 분류를 로그 한 줄로 남긴다. 열쇠와 분류만 쓰고 사용자 글, 사이트 이름은 쓰지 않는다. 운영에서 어느 멈춘 일이
 * 왜 빠졌는지 다음 브리핑의 로그로 바로 보려는 것이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BriefingStops {

    private static final int NAME_LIMIT = 30;
    private static final int PLACE_LIMIT = 20;
    private static final Duration RECORDED_MARGIN = Duration.ofDays(1);
    private static final String ACTION = "action:";

    private final BriefingStopQueries queries;
    private final StoppedWorkReads works;
    private final OpenAsks openAsks;
    private final ResultDeliveryRecorder deliveries;
    private final OwnConversations conversations;
    private final AnswerTexts texts;
    private final ProactiveCheckRepository checks;
    private final PlatformTransactionManager transactionManager;


    /**
     * 멈춘 때가 {@code now - window} 뒤인 멈춘 일이다. 멈춘 때 순으로 {@link AnswerBlocks#MAX_ITEMS} 건까지 {@code r1} 부터 번호를 붙인다. 짚은
     * 기록은 하루 더 앞까지 본다.
     */
    public List<Stop> collect(CurrentUser owner, Instant now, Duration window) {
        var read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        Instant since = now.minus(window);
        Scan scan = new Scan(owner, since);
        List<Picked> picked = read.execute(status -> scan.pick(since.minus(RECORDED_MARGIN)));
        scan.verdicts.forEach(verdict -> log.info("브리핑 멈춘 일 후보 userId={} key={} work={} result={}",
            owner.id(), verdict.key(), verdict.work(), verdict.result()));
        List<Stop> stops = new ArrayList<>();
        for (Picked work : Objects.requireNonNull(picked)) {
            Found lead = work.lead();
            String place = lead.actionId() == null ? lead.place() : works.place(lead.actionId()).orElse("");
            stops.add(new Stop("r" + (stops.size() + 1), work.name(), place, lead.at(), work.defaultChat(), work.keys(), lead.key(),
                lead.conversationId(), lead.work()));
        }
        return stops;
    }


    /**
     * [이어 하기] 를 누른 때 그 열쇠의 멈춤이 지금도 멈춤인지 다시 본다(resume-yesterday 설계 「이어 하기 API(PR2)」). {@link #collect} 와 같은 규칙으로
     * 고르되 짚은 기록으로 빼거나 건수로 자르지 않는다. 선택 카드와 질문은 열린 것으로 나오지 않으면 {@link RevisitState#ANSWERED} 다. 승인과 넘기기
     * 줄이 맵에 없으면 그 줄의 지금 상태로 판정한다.
     *
     * @param conversationId 짚은 일의 대화. 열린 것으로 나오지 않은 선택 카드와 질문은 이 대화가 지워졌으면 {@link RevisitState#CONVERSATION_GONE} 이다
     */
    public Map<String, Revisit> revisit(CurrentUser owner, Collection<String> keys, Instant since, Long conversationId) {
        var read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        return Objects.requireNonNull(read.execute(status -> new Scan(owner, since).revisit(Set.copyOf(keys), conversationId)));
    }


    /** 이름 후보에 쓰는 글의 첫 줄을 코드 포인트 수로 자른다. */
    static String firstLine(String text, int limit) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String line = text.strip().lines().findFirst().orElse("").strip();
        return line.codePointCount(0, line.length()) <= limit ? line : line.substring(0, line.offsetByCodePoints(0, limit));
    }


    private static String questionPlace(List<AskContent.Question> questions) {
        if (questions.isEmpty()) {
            return "";
        }
        AskContent.Question first = questions.getFirst();
        return first.header() != null && !first.header().isBlank() ? first.header() : firstLine(first.text(), PLACE_LIMIT);
    }


    /**
     * 카드 하나다.
     *
     * @param work 일 열쇠
     * @param name 일 카드의 큰 작업 이름(없으면 첫 하위 작업 이름)이나 맡긴 일의 작업 이름. 없으면 null
     */
    private record Card(String work, TaskCardState state, String name, List<AgentExecution> members) {

        static Card of(TaskCardBundle bundle) {
            TaskCardView view = bundle.view();
            String work = view.answerExecutionId() != null ? "answer:" + view.answerExecutionId()
                : view.taskId() != null ? "task:" + view.taskId() : "work:" + view.workId();
            String name = view.taskId() == null && view.workId() != null
                ? Optional.ofNullable(view.workTitle()).filter(title -> !title.isBlank())
                    .or(() -> view.subtasks().stream().map(SubtaskLineView::name).filter(Objects::nonNull).findFirst())
                    .orElse(null)
                : view.title();
            return new Card(work, view.state(), name, bundle.members());
        }
    }

    /**
     * 멈춤 하나다.
     *
     * @param roots 이 멈춤을 낸 실행 트리의 루트. 결과를 전한 답이면 원래 루트도 든다
     * @param nameRoot 이름 후보로 질문을 읽을 루트
     * @param actionId 승인과 넘기기 줄의 공개 번호. 멈춘 자리를 트랜잭션 밖에서 읽는다
     * @param place 선택 카드와 질문의 멈춘 자리
     * @param expiredAt 만료 승인이 만료된 시각
     * @param askIndex 선택 카드의 답하지 않은 첫 카드 순번. 선택 카드가 아니면 null
     */
    private record Found(String key, Instant at, Long conversationId, String work, Card card, Set<Long> roots, Long nameRoot, UUID actionId,
        String place, Instant expiredAt, Integer askIndex) {

        boolean ask() {
            return askIndex != null;
        }
    }

    private record Picked(Found lead, List<String> keys, String name, boolean defaultChat) {
    }

    /**
     * 후보 하나를 넣었는지와 뺀 까닭이다. 로그에만 쓴다.
     *
     * @param result {@code KEPT}, 아니면 뺀 까닭의 분류(예: {@code HANDOFF_CLOSED_PLUGIN_SUCCEEDED}, {@code CONTINUED}, {@code WORK_FAILED})
     */
    private record Verdict(String key, String work, String result) {
    }

    /** 일의 마지막 실행 상태다. 실패했으면 그 일의 멈춤이 모두 풀리고, 아직 돌면 선택 카드가 풀린다. */
    private enum WorkRun {
        FAILED,
        RUNNING,
        IDLE
    }

    /** 한 번 모으는 동안의 읽은 것이다. 트랜잭션 안에서만 쓴다. */
    private final class Scan {
        private final CurrentUser owner;
        private final Instant since;
        private final Map<Long, AgentExecution> runs = new HashMap<>();
        private final Map<Long, Set<String>> plugins = new HashMap<>();
        private final Set<Long> browser = new HashSet<>();
        private final Map<UUID, Card> cardOfAction = new HashMap<>();
        private final Map<Long, Card> cardOfRun = new HashMap<>();
        private final List<Found> found = new ArrayList<>();
        /** 모을 때 후보마다 정한 결과다. */
        private final List<Verdict> verdicts = new ArrayList<>();
        /** 다시 보는 멈춤 열쇠다. 지금은 멈춤이 아닌 승인과 넘기기 줄도 대화와 카드의 까닭을 보려고 넣는다. */
        private Set<String> wanted = Set.of();
        /** 다시 볼 때 짚은 일의 대화다. 열린 질문이 없어도 그 대화의 카드를 읽어 닫힌 질문의 까닭을 본다. */
        private Long focus;
        private List<StopActionRow> rows = List.of();
        private Map<Long, Conversation> active = Map.of();
        /** 답하지 않은 채 하위 작업이 끝난 질문의 열쇠와 그 까닭이다. 다시 볼 때 답함과 구분한다. */
        private final Map<String, RevisitState> closedQuestions = new HashMap<>();


        Scan(CurrentUser owner, Instant since) {
            this.owner = owner;
            this.since = since;
        }


        List<Picked> pick(Instant recordedSince) {
            scan();
            return group(recordedSince);
        }


        Map<String, Revisit> revisit(Set<String> keys, Long conversationId) {
            wanted = keys;
            focus = conversationId;
            scan();
            List<Found> open = found.stream().filter(stop -> wanted.contains(stop.key()) || inWindow(stop))
                .filter(stop -> state(stop) == RevisitState.OPEN)
                .toList();
            Map<String, WorkRun> workRuns = new HashMap<>();
            open.stream().collect(Collectors.groupingBy(Found::work)).forEach((work, stops) -> workRuns.put(work, workRun(stops)));
            Map<String, Revisit> revisits = new LinkedHashMap<>();
            for (Found stop : found) {
                if (!wanted.contains(stop.key()) || revisits.containsKey(stop.key())) {
                    continue;
                }
                RevisitState state = state(stop);
                WorkRun run = workRuns.getOrDefault(stop.work(), WorkRun.IDLE);
                if (state == RevisitState.OPEN && run == WorkRun.FAILED) {
                    state = RevisitState.FAILED;
                } else if (state == RevisitState.OPEN && run == WorkRun.RUNNING && stop.ask()) {
                    state = RevisitState.RUNNING;
                }
                revisits.put(stop.key(), revisitOf(stop, state));
            }
            // 열린 것으로 나오지 않은 선택 카드와 질문은 대화가 지워졌거나, 답하지 않은 채 하위 작업이 끝났거나, 답했거나 입력창의 답으로 이어졌다
            RevisitState unseen = gone(conversationId) ? RevisitState.CONVERSATION_GONE : RevisitState.ANSWERED;
            keys.stream().filter(key -> !revisits.containsKey(key) && !key.startsWith(ACTION))
                .forEach(key -> revisits.put(key, new Revisit(key, unseen == RevisitState.ANSWERED ? closedQuestions.getOrDefault(key, unseen) : unseen,
                    null, null, false, null, null, null)));
            return revisits;
        }


        private boolean gone(Long conversationId) {
            if (conversationId == null) {
                return false;
            }
            Conversation conversation = active.containsKey(conversationId) ? active.get(conversationId)
                : conversations.activeOf(owner, Set.of(conversationId)).get(conversationId);
            return conversation == null || conversation.purpose().isCheck();
        }


        private Revisit revisitOf(Found stop, RevisitState state) {
            Conversation conversation = active.get(stop.conversationId());
            AgentExecution root = stop.nameRoot() == null ? null : runs.get(stop.nameRoot());
            return new Revisit(stop.key(), state, stop.at(), stop.conversationId(),
                conversation != null && conversation.purpose() == ConversationPurpose.ROOM, stop.askIndex(),
                root == null ? null : root.conversationId(), root == null ? null : root.questionMessageId());
        }


        private void scan() {
            rows = queries.findActionRows(owner.id(), since);
            List<Long> browserRuns = queries.findBrowserToolStarts(owner.id(), since).stream()
                .filter(start -> WithheldToolContent.browser(start.toolName()) || WithheldToolContent.browser(start.calledToolName()))
                .map(ToolStartRow::executionId)
                .toList();
            load(Stream.concat(rows.stream().map(StopActionRow::originExecutionId), browserRuns.stream()).toList());
            for (StopActionRow row : rows) {
                Long root = root(row.originExecutionId());
                if (root != null) {
                    plugins.computeIfAbsent(root, id -> new HashSet<>()).add(row.connectorId());
                }
            }
            browserRuns.stream().map(this::root).filter(Objects::nonNull).forEach(browser::add);

            Set<Long> judgedConversations = runs.values().stream()
                .filter(run -> judged(run.treeRootId()))
                .map(AgentExecution::conversationId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
            Set<Long> interest = new HashSet<>(judgedConversations);
            interest.addAll(queries.findOpenQuestionConversations(owner.id(), since));
            if (focus != null) {
                interest.add(focus);
            }
            active = conversations.activeOf(owner, interest);
            active.values().stream().filter(conversation -> !conversation.purpose().isCheck()).forEach(this::cards);

            rows.stream().filter(row -> row.stop() || wanted.contains(ACTION + row.publicId())).forEach(this::action);
            rows.stream().filter(row -> row.need() != null && row.handoffClosedAt() != null)
                .forEach(row -> verdicts.add(new Verdict(ACTION + row.publicId(), workOf(row), "HANDOFF_CLOSED_" + row.handoffOutcome())));
            judgedConversations.stream().filter(active::containsKey).forEach(this::asks);
        }


        /** 그 실행들과 그 트리를 읽는다. 이미 읽은 트리는 다시 읽지 않는다. */
        private void load(Collection<Long> ids) {
            Set<Long> missing = ids.stream().filter(Objects::nonNull).filter(id -> !runs.containsKey(id)).collect(Collectors.toSet());
            if (missing.isEmpty()) {
                return;
            }
            List<AgentExecution> read = queries.findByIdIn(missing);
            Set<Long> roots = read.stream().map(AgentExecution::treeRootId).filter(id -> !runs.containsKey(id)).collect(Collectors.toSet());
            read.forEach(run -> runs.put(run.id(), run));
            if (!roots.isEmpty()) {
                queries.findByIdInOrRootExecutionIdIn(roots, roots).forEach(run -> runs.put(run.id(), run));
            }
        }


        private Long root(Long executionId) {
            AgentExecution run = executionId == null ? null : runs.get(executionId);
            return run == null ? null : run.treeRootId();
        }


        /** 그 트리에 플러그인 판정 줄이나 「내 브라우저」 도구 사건이 있다. */
        private boolean judged(Long root) {
            return root != null && (plugins.containsKey(root) || browser.contains(root));
        }


        private void cards(Conversation conversation) {
            for (TaskCardBundle bundle : works.bundles(owner, conversation.id())) {
                Card card = Card.of(bundle);
                bundle.rows().stream().map(TaskActionRow::publicId).forEach(id -> cardOfAction.put(id, card));
                bundle.members().forEach(run -> cardOfRun.put(run.id(), card));
                if (bundle.view().taskId() != null) {
                    cardOfRun.put(bundle.view().taskId(), card);
                }
                bundle.view().asks().stream().filter(ask -> ask.state() == AskState.CLOSED).forEach(ask -> closedQuestions.put(
                    "question:" + ask.askId(), ask.closedReason() == AskClosedReason.STOPPED ? RevisitState.CARD_STOPPED : RevisitState.FAILED));
                List<WorkAskView> open = bundle.view().asks().stream().filter(ask -> ask.state() == AskState.OPEN).toList();
                load(open.stream().map(WorkAskView::askId).toList());
                for (WorkAskView ask : open) {
                    Long root = root(ask.askId());
                    found.add(new Found("question:" + ask.askId(), ask.askedAt(), conversation.id(), card.work(), card,
                        root == null ? Set.of() : Set.of(root), root, null, questionPlace(ask.questions()), null, null));
                }
            }
        }


        private void action(StopActionRow row) {
            Card card = cardOfAction.get(row.publicId());
            Long root = root(row.originExecutionId());
            found.add(new Found(ACTION + row.publicId(), row.stoppedAt(), row.conversationId(), workOf(row), card,
                root == null ? Set.of() : Set.of(root), root, row.publicId(), null, row.expired() ? row.decidedAt() : null, null));
        }


        private String workOf(StopActionRow row) {
            Card card = cardOfAction.get(row.publicId());
            return card != null ? card.work() : "answer:" + root(row.originExecutionId());
        }


        /**
         * 일하던 답의 답하지 않은 선택 카드다. 맡긴 일의 결과를 전한 turn 의 답은 전달 기록으로 원래 실행의 트리를 함께 본다. 바로 다음 내 글로 돈 turn 이 같은
         * 플러그인을 썼거나 둘 다 「내 브라우저」 를 썼으면 이어진 것으로 뺀다. 넘기기를 닫고 이어 간 turn 처럼 일 카드에 묶인 답은 그 카드의 일로 든다.
         */
        private void asks(Long conversationId) {
            Set<Long> candidates = runs.values().stream()
                .filter(run -> conversationId.equals(run.conversationId()) && judged(run.treeRootId()))
                .map(AgentExecution::id)
                .collect(Collectors.toSet());
            Map<Long, Long> delegatedOf = new HashMap<>();
            deliveries.delegationTurns(conversationId).forEach((delegated, turn) -> {
                if (judged(root(delegated))) {
                    delegatedOf.put(turn.executionId(), delegated);
                }
            });
            load(delegatedOf.keySet());
            candidates.addAll(delegatedOf.keySet());
            List<OpenAsk> open = openAsks.of(conversationId, candidates);
            Map<Long, List<AgentExecution>> next = queries.findByConversationIdAndQuestionMessageIdIn(conversationId,
                open.stream().map(OpenAsk::nextQuestionId).filter(Objects::nonNull).toList()).stream()
                .collect(Collectors.groupingBy(AgentExecution::questionMessageId));
            for (OpenAsk ask : open) {
                Long delegated = delegatedOf.get(ask.executionId());
                Long origin = root(delegated);
                Set<Long> roots = Stream.of(root(ask.executionId()), origin).filter(Objects::nonNull).collect(Collectors.toSet());
                if (continued(roots, next.getOrDefault(ask.nextQuestionId(), List.of()))) {
                    verdicts.add(new Verdict("ask:" + ask.messageId(), "answer:" + (origin != null ? origin : ask.executionId()),
                        "CONTINUED"));
                    continue;
                }
                Card card = cardOfRun.get(delegated != null ? delegated : ask.executionId());
                String work = card != null ? card.work() : "answer:" + (origin != null ? origin : ask.executionId());
                found.add(new Found("ask:" + ask.messageId(), ask.createdAt(), conversationId, work, card, roots,
                    origin != null ? origin : root(ask.executionId()), null, ask.place(), null, ask.askIndex()));
            }
        }


        private boolean continued(Set<Long> roots, List<AgentExecution> nextTurns) {
            Set<String> used = roots.stream().flatMap(root -> plugins.getOrDefault(root, Set.of()).stream()).collect(Collectors.toSet());
            boolean usedBrowser = roots.stream().anyMatch(browser::contains);
            return nextTurns.stream().map(AgentExecution::treeRootId).anyMatch(next -> (usedBrowser && browser.contains(next))
                || plugins.getOrDefault(next, Set.of()).stream().anyMatch(used::contains));
        }


        private boolean inWindow(Found stop) {
            return stop.at() != null && !stop.at().isBefore(since);
        }


        /** 대화와 트리, 카드로 본 멈춤의 상태다. 일의 마지막 실행으로 보는 까닭은 {@link #workRun} 이 더한다. */
        private RevisitState state(Found stop) {
            Conversation conversation = active.get(stop.conversationId());
            if (conversation == null || conversation.purpose().isCheck()) {
                return RevisitState.CONVERSATION_GONE;
            }
            if (stop.roots().stream().map(runs::get).anyMatch(run -> run != null && run.unattended())) {
                return RevisitState.UNATTENDED;
            }
            if (stop.card() != null && stop.card().state() == TaskCardState.STOPPED) {
                return RevisitState.CARD_STOPPED;
            }
            boolean continued = stop.expiredAt() != null && rows.stream()
                .anyMatch(row -> row.createdAt().isAfter(stop.expiredAt()) && stop.work().equals(workOf(row)));
            if (continued) {
                return RevisitState.EXPIRED_CONTINUED;
            }
            return laterSucceeded(stop) ? RevisitState.LATER_SUCCEEDED : RevisitState.OPEN;
        }


        /**
         * 열린 넘기기 뒤 같은 일에서 같은 플러그인의 승인한 쓰기가 성공했는가. 성공했으면 그 일은 넘기기를 지나 끝났다. 승인 대기와 만료 승인은 보지 않는다. 한
         * 일에서 메일 두 통을 보내다 하나만 승인한 것처럼, 다른 승인의 성공이 그 승인을 풀지 않는다. 선택 카드와 질문도 보지 않는다.
         */
        private boolean laterSucceeded(Found stop) {
            Optional<StopActionRow> handoff = stop.actionId() == null ? Optional.empty() : rows.stream()
                .filter(row -> stop.actionId().equals(row.publicId()) && row.openHandoff())
                .findFirst();
            return handoff.isPresent() && rows.stream().anyMatch(row -> row.status() == ActionStatus.SUCCEEDED
                && !row.publicId().equals(stop.actionId())
                && row.createdAt().isAfter(stop.at())
                && stop.work().equals(workOf(row))
                && handoff.get().connectorId().equals(row.connectorId()));
        }


        private List<Picked> group(Instant recordedSince) {
            Set<String> recorded = checks.findResumeItemsSince(owner.id(), recordedSince).stream()
                .flatMap(items -> items.items().stream())
                .flatMap(item -> item.stops().stream())
                .collect(Collectors.toSet());
            Map<String, List<Found>> byWork = new LinkedHashMap<>();
            for (Found stop : found) {
                if (!inWindow(stop)) {
                    verdict(stop, "OUT_OF_WINDOW");
                    continue;
                }
                RevisitState state = state(stop);
                if (state != RevisitState.OPEN) {
                    verdict(stop, state.name());
                    continue;
                }
                byWork.computeIfAbsent(stop.work(), work -> new ArrayList<>()).add(stop);
            }
            Comparator<Found> early = Comparator.comparing(Found::at).thenComparing(Found::key);
            List<List<Found>> works = new ArrayList<>();
            for (List<Found> stops : byWork.values()) {
                String dropped = workRun(stops) == WorkRun.FAILED ? "WORK_FAILED" : "WORK_RUNNING";
                List<Found> live = live(stops);
                stops.stream().filter(stop -> !live.contains(stop)).forEach(stop -> verdict(stop, dropped));
                if (live.isEmpty()) {
                    continue;
                }
                if (recorded.containsAll(live.stream().map(Found::key).toList())) {
                    live.forEach(stop -> verdict(stop, "RECORDED"));
                    continue;
                }
                works.add(live.stream().sorted(early).toList());
            }
            works.sort(Comparator.comparing(stops -> stops.getFirst(), early));
            works.stream().skip(AnswerBlocks.MAX_ITEMS).flatMap(List::stream).forEach(stop -> verdict(stop, "OVER_LIMIT"));
            List<List<Found>> kept = works.stream().limit(AnswerBlocks.MAX_ITEMS).toList();
            kept.stream().flatMap(List::stream).forEach(stop -> verdict(stop, "KEPT"));
            return kept.stream().map(this::picked).toList();
        }


        private void verdict(Found stop, String result) {
            verdicts.add(new Verdict(stop.key(), stop.work(), result));
        }


        /** 일의 마지막에 시작한 실행이 실패했으면 비운다. 아직 도는 실행이 있으면 선택 카드를 뺀다. */
        private List<Found> live(List<Found> stops) {
            return switch (workRun(stops)) {
                case FAILED -> List.of();
                case RUNNING -> stops.stream().filter(stop -> !stop.ask()).toList();
                case IDLE -> stops;
            };
        }


        private WorkRun workRun(List<Found> stops) {
            Set<Long> roots = stops.stream().flatMap(stop -> stop.roots().stream()).collect(Collectors.toSet());
            List<AgentExecution> workRuns = Stream.concat(
                runs.values().stream().filter(run -> roots.contains(run.treeRootId())),
                stops.stream().map(Found::card).filter(Objects::nonNull).flatMap(card -> card.members().stream())).toList();
            boolean failed = workRuns.stream()
                .max(Comparator.comparing(AgentExecution::startedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                    .thenComparing(AgentExecution::id))
                .filter(run -> run.status() == ExecutionStatus.FAILED)
                .isPresent();
            if (failed) {
                return WorkRun.FAILED;
            }
            return workRuns.stream().anyMatch(run -> run.status() == ExecutionStatus.RUNNING) ? WorkRun.RUNNING : WorkRun.IDLE;
        }


        private Picked picked(List<Found> stops) {
            Found lead = stops.getFirst();
            Conversation conversation = active.get(lead.conversationId());
            String name = stops.stream().map(Found::card).filter(Objects::nonNull).map(Card::name)
                .filter(text -> text != null && !text.isBlank())
                .findFirst()
                .or(() -> question(lead))
                .orElse(conversation.title());
            return new Picked(lead, stops.stream().map(Found::key).toList(), name, conversation.purpose() == ConversationPurpose.ROOM);
        }


        private Optional<String> question(Found lead) {
            AgentExecution root = lead.nameRoot() == null ? null : runs.get(lead.nameRoot());
            if (root == null || root.questionMessageId() == null || root.conversationId() == null) {
                return Optional.empty();
            }
            String text = texts.ofMessages(root.conversationId(), List.of(root.questionMessageId())).get(root.questionMessageId());
            return Optional.ofNullable(firstLine(text, NAME_LIMIT));
        }
    }

}
