package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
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
import com.bifos.assistant.connector.handoff.application.dto.ExpiredLogin;
import com.bifos.assistant.connector.handoff.application.dto.ExpiredLoginState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardBundle;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.WorkAskView;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.orchestration.subtask.application.dto.AskClosedReason;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.BriefingStopTypes.Card;
import com.bifos.assistant.task.application.BriefingStopTypes.Found;
import com.bifos.assistant.task.application.BriefingStopTypes.Picked;
import com.bifos.assistant.task.application.BriefingStopTypes.Verdict;
import com.bifos.assistant.task.application.BriefingStopTypes.WorkRun;
import com.bifos.assistant.task.application.dto.OpenFilter;
import com.bifos.assistant.task.application.dto.Revisit;
import com.bifos.assistant.task.application.dto.RevisitState;
import com.bifos.assistant.task.infra.repository.BriefingStopQueries;
import com.bifos.assistant.task.infra.projection.StopActionRow;
import com.bifos.assistant.task.infra.projection.ToolSiteRow;
import com.bifos.assistant.task.infra.projection.ToolStartRow;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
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
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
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

    private static final Duration RECORDED_MARGIN = Duration.ofDays(1);
    private static final String ACTION = "action:";
    private static final String ASK = "ask:";
    private static final String QUESTION = "question:";

    /** 웹 항목의 읽기 turn 을 찾아볼 앞 폭이다. 로그인 줄을 누른 날이 멈춤을 모으는 폭보다 앞일 수 있다. 읽기 turn 의 범위를 찾는 폭과 같다. */
    private static final Duration WEB_READ_SCAN = BriefingWebReads.SCAN;

    private final BriefingStopQueries queries;
    private final StoppedWorkReads works;
    private final OpenAsks openAsks;
    private final ResultDeliveryRecorder deliveries;
    private final OwnConversations conversations;
    private final AnswerTexts texts;
    private final ProactiveCheckRepository checks;
    private final WorkMembership membership;
    private final PlatformTransactionManager transactionManager;
    private final ChatMessageRepository messages;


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
        logVerdicts("브리핑", owner, scan);
        return stops(Objects.requireNonNull(picked), true);
    }


    /**
     * 보드 대기 카드의 이어 하기와 비서 제안 입력이 쓰는 하다 만 일이다(docs/features/agent/task-catalog/design.md 의 「이어서 하기 원본(PR3)」). {@link #collect} 와 같은 판정이되 짚은 기록을
     * 보지 않고 바깥에서 준 열쇠({@link OpenFilter})를 빼고 넣는다. 일의 열쇠에서 뺀 열쇠는 지우고 남는 열쇠가 없으면 그 일을 뺀다.
     * 멈춘 자리는 읽지 않고 빈 글로 둔다. 넘기기 사이트 이름을 읽으면 CDP 를 부를 수 있다.
     */
    public List<Stop> collectOpen(CurrentUser owner, Instant now, Duration window, OpenFilter filter) {
        var read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        Scan scan = new Scan(owner, now.minus(window));
        List<Picked> picked = read.execute(status -> scan.pickOpen(filter));
        if (filter.boardKeys().isEmpty()) {
            logVerdicts("맡길 일", owner, scan);
        } else {
            // 보드와 이어 하기는 보드를 읽을 때마다 부르므로 후보마다 줄을 남기지 않고 결과별 수 한 줄로 줄인다(task-catalog 설계 PR7 응답 시간)
            log.info("보드 이어 하기 멈춘 일 후보 userId={} asked={} results={}", owner.id(), filter.boardKeys().size(),
                scan.verdicts.stream().collect(Collectors.groupingBy(Verdict::result, TreeMap::new, Collectors.counting())));
        }
        return stops(Objects.requireNonNull(picked), false);
    }


    /**
     * 요청자의 기록에서 그 멈춤 열쇠가 멈춘 때다. 이어 하기가 열쇠의 일을 다시 모을 앞 폭을 고정 폭이 아니라 이 때로 정한다(docs/features/agent/task-catalog/design.md
     * 의 「보드 대기 카드의 이어 하기(PR7)」 5번). 승인과 넘기기는 그 줄의 만든 때와 넘기기를 연 때 가운데 이른 쪽, 선택 카드는 그 메시지의 만든 때, 질문은 물은 실행의
     * 시작 때다. 꼴이 틀렸거나 남의 것이거나 없으면 비어 있다.
     */
    public Optional<Instant> stoppedAt(CurrentUser user, String key) {
        var read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        try {
            if (key.startsWith(ACTION)) {
                return works.stoppedAt(user.id(), UUID.fromString(key.substring(ACTION.length())));
            }
            if (key.startsWith(ASK)) {
                Long id = Long.valueOf(key.substring(ASK.length()));
                return Objects.requireNonNull(read.execute(status -> messages.findById(id)
                    .filter(message -> conversations.activeOf(user, List.of(message.conversationId())).containsKey(message.conversationId()))
                    .map(ChatMessage::createdAt)));
            }
            if (key.startsWith(QUESTION)) {
                Long id = Long.valueOf(key.substring(QUESTION.length()));
                return Objects.requireNonNull(read.execute(status -> queries.findByIdIn(List.of(id)).stream()
                    .filter(run -> Objects.equals(run.userId(), user.id()))
                    .map(AgentExecution::startedAt)
                    .findFirst()));
            }
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
        return Optional.empty();
    }


    private List<Stop> stops(List<Picked> picked, boolean places) {
        List<Stop> stops = new ArrayList<>();
        for (Picked work : picked) {
            Found lead = work.lead();
            // 모델에 주는 자리와 답에 저장하는 줄은 같다. 사이트가 밝힌 이름을 넣으면 답장과 이어 하기에서 모델 입력으로 돌아온다.
            String place = !places ? "" : lead.actionId() == null ? lead.place() : works.place(lead.actionId()).orElse("");
            stops.add(BriefingStopTypes.stop(stops.size() + 1, work, place));
        }
        return stops;
    }


    private static void logVerdicts(String where, CurrentUser owner, Scan scan) {
        scan.verdicts.forEach(verdict -> log.info("{} 멈춘 일 후보 userId={} key={} work={} result={}", where, owner.id(), verdict.key(),
            verdict.work(), verdict.result()));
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


    /** 한 번 모으는 동안의 읽은 것이다. 트랜잭션 안에서만 쓴다. */
    private final class Scan {
        private final CurrentUser owner;
        private final Instant since;
        private final Map<Long, AgentExecution> runs = new HashMap<>();
        private final Map<Long, Set<String>> plugins = new HashMap<>();
        private final Set<Long> browser = new HashSet<>();
        private final Map<Long, Set<String>> browserSites = new HashMap<>(); // 실행 트리마다 「내 브라우저」 가 다룬 사이트(등록 도메인)
        private final Map<UUID, Card> cardOfAction = new HashMap<>();
        private final Map<Long, Card> cardOfRun = new HashMap<>();
        private final List<Found> found = new ArrayList<>();
        /** 모을 때 후보마다 정한 결과다. */
        private final List<Verdict> verdicts = new ArrayList<>();
        /** 다시 보는 멈춤 열쇠다. 지금은 멈춤이 아닌 승인과 넘기기 줄도 대화와 카드의 까닭을 보려고 넣는다. */
        private Set<String> wanted = Set.of();
        /** 다시 볼 때 짚은 일의 대화다. 열린 질문이 없어도 그 대화의 카드를 읽어 닫힌 질문의 까닭을 본다. */
        private Long focus;
        /** 탭이 다시 넣을 멈춤 열쇠와 놓은 시각이다. 놓은 뒤 같은 일에 새 판정 줄이 있으면 넣지 않는다. */
        private Map<String, Instant> released = Map.of();
        /** 남길 일의 멈춤 열쇠다. 비어 있지 않으면 이 열쇠가 든 일만 상한으로 자르기 전에 남긴다({@link OpenFilter#boardKeys()}). */
        private Set<String> boardKeys = Set.of();
        private List<StopActionRow> rows = List.of();
        private Map<Long, Conversation> active = Map.of();
        /** 시간이 지나 닫힌 로그인 카드마다 기다리던 일의 지금 상태와 로그인할 곳이다. */
        private Map<UUID, ExpiredLogin> expiredLogins = Map.of();
        /** 답하지 않은 채 하위 작업이 끝난 질문의 열쇠와 그 까닭이다. 다시 볼 때 답함과 구분한다. */
        private final Map<String, RevisitState> closedQuestions = new HashMap<>();


        Scan(CurrentUser owner, Instant since) {
            this.owner = owner;
            this.since = since;
        }


        List<Picked> pick(Instant recordedSince) {
            scan();
            Set<String> recorded = checks.findResumeItemsSince(owner.id(), recordedSince).stream()
                .flatMap(items -> items.items().stream())
                .flatMap(item -> item.stops().stream())
                .collect(Collectors.toSet());
            return group(recorded, false);
        }


        List<Picked> pickOpen(OpenFilter filter) {
            released = filter.released();
            wanted = filter.released().keySet();
            boardKeys = filter.boardKeys();
            scan();
            return group(filter.hidden(), true);
        }


        Map<String, Revisit> revisit(Set<String> keys, Long conversationId) {
            wanted = keys;
            focus = conversationId;
            scan();
            List<Found> open = found.stream().filter(stop -> wanted.contains(stop.key()) || inWindow(stop))
                .filter(stop -> state(stop) == RevisitState.OPEN)
                .toList();
            Map<String, WorkRun> workRuns = new HashMap<>();
            open.stream().collect(Collectors.groupingBy(Found::work))
                .forEach((work, stops) -> workRuns.put(work, BriefingStopTypes.workRun(stops, runs.values())));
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
                    null, null, false, null, null, null, null)));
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
                root == null ? null : root.conversationId(), root == null ? null : root.questionMessageId(), stop.work());
        }


        private Set<Long> webReads() {
            Set<Long> roots = new HashSet<>();
            checks.findResumeItemsSince(owner.id(), since.minus(WEB_READ_SCAN)).forEach(items -> items.items().stream()
                .filter(item -> item.web() != null).forEach(item -> roots.addAll(item.runExecutionIds())));
            return roots;
        }


        private void scan() {
            rows = queries.findActionRows(owner.id(), since);
            List<Long> browserRuns = queries.findBrowserToolStarts(owner.id(), since).stream()
                .filter(start -> WithheldToolContent.browser(start.toolName()) || WithheldToolContent.browser(start.calledToolName()))
                .map(ToolStartRow::executionId)
                .toList();
            List<ToolSiteRow> siteRows = queries.findBrowserToolSites(owner.id(), since).stream().filter(row -> WithheldToolContent.browser(row.toolName())).toList();
            load(Stream.of(rows.stream().map(StopActionRow::originExecutionId), browserRuns.stream(), siteRows.stream().map(ToolSiteRow::executionId)).flatMap(ids -> ids).toList());
            // 브리핑 웹 서비스의 [이어 하기] 읽기 turn 이 띄운 로그인 카드는 멈춘 일로 모으지 않는다. 다음 브리핑이 로그인 줄로 다시 알린다
            Set<Long> webReads = webReads();
            if (!webReads.isEmpty()) {
                rows = rows.stream().filter(row -> !webReads.contains(root(row.originExecutionId()))).toList();
            }
            for (StopActionRow row : rows) {
                Long root = root(row.originExecutionId());
                if (root != null) {
                    plugins.computeIfAbsent(root, id -> new HashSet<>()).add(row.connectorId());
                }
            }
            browserRuns.stream().map(this::root).filter(Objects::nonNull).forEach(browser::add);
            siteRows.forEach(row -> Optional.ofNullable(root(row.executionId())).ifPresent(root -> browserSites.computeIfAbsent(root, id -> new HashSet<>()).addAll(BriefingStopTypes.sites(row.detail()))));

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

            expiredLogins = works.expiredLogins(owner.id(), rows.stream().filter(StopActionRow::expiredLogin).map(StopActionRow::publicId).toList());
            rows.stream().filter(row -> row.stop() || wanted.contains(ACTION + row.publicId())).forEach(this::action);
            rows.stream().filter(row -> row.need() != null && row.handoffClosedAt() != null && !row.expiredLogin())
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
                List<WorkAskView> open = bundle.view().asks().stream()
                    .filter(ask -> ask.state() == AskState.OPEN && !membership.inPromotedWork(ask.askId())).toList();
                load(open.stream().map(WorkAskView::askId).toList());
                for (WorkAskView ask : open) {
                    Long root = root(ask.askId());
                    found.add(new Found("question:" + ask.askId(), ask.askedAt(), conversation.id(), card.work(), card,
                        root == null ? Set.of() : Set.of(root), root, null, BriefingStopTypes.questionPlace(ask.questions()), null, null));
                }
            }
        }


        private void action(StopActionRow row) {
            ExpiredLogin login = expiredLogins.get(row.publicId());
            Instant expiredAt = row.expired() ? row.decidedAt()
                : login != null && login.state() == ExpiredLoginState.ANSWER ? row.handoffClosedAt() : null;
            Card card = cardOfAction.get(row.publicId());
            Long root = root(row.originExecutionId());
            found.add(new Found(ACTION + row.publicId(), row.stoppedAt(), row.conversationId(), workOf(row), card,
                root == null ? Set.of() : Set.of(root), root, row.publicId(), null, expiredAt, null));
        }


        private String workOf(StopActionRow row) {
            Card card = cardOfAction.get(row.publicId());
            return card != null ? card.work() : "answer:" + root(row.originExecutionId());
        }


        /**
         * 일하던 답의 답하지 않은 선택 카드다. 맡긴 일의 결과를 전한 turn 의 답은 전달 기록으로 원래 실행의 트리를 함께 본다. 바로 다음 내 글로 돈 turn 이 같은
         * 플러그인을 썼거나 둘 다 「내 브라우저」 로 같은 사이트를 썼으면 이어진 것으로 뺀다. 넘기기를 닫고 이어 간 turn 처럼 일 카드에 묶인 답은 그 카드의 일로 든다.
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
                if (BriefingStopTypes.continued(roots, next.getOrDefault(ask.nextQuestionId(), List.of()), plugins, browserSites)) {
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


        private boolean inWindow(Found stop) {
            return stop.at() != null && !stop.at().isBefore(since);
        }


        private RevisitState state(Found stop) {
            Conversation conversation = active.get(stop.conversationId());
            if (conversation == null || conversation.purpose().isCheck()) {
                return RevisitState.CONVERSATION_GONE;
            }
            if (stop.roots().stream().map(runs::get).anyMatch(run -> run != null && run.unattended())) {
                return RevisitState.UNATTENDED;
            }
            // 다시 시키려고 하위 작업을 그만둬 놓은 멈춤은 그 카드가 그만둠이어도 사람이 그만둔 일이 아니다
            if (stop.card() != null && stop.card().state() == TaskCardState.STOPPED && !released.containsKey(stop.key())) {
                return RevisitState.CARD_STOPPED;
            }
            RevisitState login = expiredLogin(stop);
            if (login != RevisitState.OPEN) {
                return login;
            }
            boolean continued = stop.expiredAt() != null && rows.stream()
                .anyMatch(row -> row.createdAt().isAfter(stop.expiredAt()) && stop.work().equals(workOf(row)));
            if (continued) {
                return RevisitState.EXPIRED_CONTINUED;
            }
            Instant releasedAt = released.get(stop.key());
            if (releasedAt != null && rows.stream().anyMatch(row -> row.createdAt().isAfter(releasedAt) && stop.work().equals(workOf(row)))) {
                return RevisitState.RELEASED_CONTINUED;
            }
            return laterSucceeded(stop) ? RevisitState.LATER_SUCCEEDED : RevisitState.OPEN;
        }


        /**
         * 시간이 지나 닫힌 로그인 카드가 풀린 까닭이다. 만료된 로그인이 아니거나 아직 멈춤이면 {@link RevisitState#OPEN} 이다. 하위 작업의 카드는 옆 하위 작업이
         * 더 돌아 새 판정 줄을 남겨도 그 하위 작업이 만료로 끝난 채면 멈춤이다.
         */
        private RevisitState expiredLogin(Found stop) {
            ExpiredLogin login = stop.actionId() == null ? null : expiredLogins.get(stop.actionId());
            if (login == null) {
                return RevisitState.OPEN;
            }
            return switch (login.state()) {
                case CONTINUED -> RevisitState.EXPIRED_CONTINUED;
                case BLOCKED -> RevisitState.LOGIN_BLOCKED;
                case STOPPED -> RevisitState.CARD_STOPPED;
                case UNATTENDED -> RevisitState.UNATTENDED;
                case ANSWER, SUBTASK -> nextTurnContinued(stop, login) ? RevisitState.EXPIRED_CONTINUED : RevisitState.OPEN;
            };
        }


        /** 카드가 만료된 뒤 바로 다음 내 글로 돈 turn 이 그 카드의 플러그인이나 사이트를 다시 썼는가. */
        private boolean nextTurnContinued(Found stop, ExpiredLogin login) {
            Instant closedAt = rows.stream().filter(row -> stop.actionId().equals(row.publicId())).map(StopActionRow::handoffClosedAt)
                .findFirst().orElse(null);
            return closedAt != null && queries.findOwnTurnsSince(stop.conversationId(), closedAt, PageRequest.of(0, 1)).stream().map(AgentExecution::treeRootId)
                .anyMatch(next -> login.usedBy(plugins.getOrDefault(next, Set.of()), browserSites.getOrDefault(next, Set.of())));
        }


        /**
         * 넘기기(열린 것과 만료된 로그인) 뒤 같은 일에서 같은 플러그인의 승인한 쓰기가 성공했는가. 성공했으면 그 일은 넘기기를 지나 끝났다. 승인 대기와 만료 승인은 보지 않는다. 한
         * 일에서 메일 두 통을 보내다 하나만 승인한 것처럼, 다른 승인의 성공이 그 승인을 풀지 않는다. 선택 카드와 질문도 보지 않는다.
         */
        private boolean laterSucceeded(Found stop) {
            Optional<StopActionRow> handoff = stop.actionId() == null ? Optional.empty() : rows.stream()
                .filter(row -> stop.actionId().equals(row.publicId()) && (row.openHandoff() || row.expiredLogin()))
                .findFirst();
            return handoff.isPresent() && rows.stream().anyMatch(row -> row.status() == ActionStatus.SUCCEEDED
                && !row.publicId().equals(stop.actionId())
                && row.createdAt().isAfter(stop.at())
                && stop.work().equals(workOf(row))
                && handoff.get().connectorId().equals(row.connectorId()));
        }


        /**
         * 일 하나로 묶는다.
         *
         * @param skipped 브리핑이면 짚은 열쇠다. 일의 열쇠가 모두 짚은 것이면 그 일을 뺀다. 탭이면 뺄 열쇠다. 일의 열쇠에서 지우고 남는 열쇠가 없으면 그 일을 뺀다
         * @param open 탭의 모음인가
         */
        private List<Picked> group(Set<String> skipped, boolean open) {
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
                String dropped = BriefingStopTypes.workRun(stops, runs.values()) == WorkRun.FAILED ? "WORK_FAILED" : "WORK_RUNNING";
                List<Found> live = BriefingStopTypes.live(stops, runs.values());
                stops.stream().filter(stop -> !live.contains(stop)).forEach(stop -> verdict(stop, dropped));
                if (live.isEmpty()) {
                    continue;
                }
                if (open && !boardKeys.isEmpty() && live.stream().noneMatch(stop -> boardKeys.contains(stop.key()))) {
                    live.forEach(stop -> verdict(stop, "NOT_ASKED"));
                    continue;
                }
                List<Found> shown = live;
                if (open) {
                    live.stream().filter(stop -> skipped.contains(stop.key())).forEach(stop -> verdict(stop, "HIDDEN"));
                    shown = live.stream().filter(stop -> !skipped.contains(stop.key())).toList();
                    if (shown.isEmpty()) {
                        continue;
                    }
                } else if (skipped.containsAll(live.stream().map(Found::key).toList())) {
                    live.forEach(stop -> verdict(stop, "RECORDED"));
                    continue;
                }
                works.add(shown.stream().sorted(early).toList());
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


        private Picked picked(List<Found> stops) {
            Found lead = stops.getFirst();
            Conversation conversation = active.get(lead.conversationId());
            String name = stops.stream().map(Found::card).filter(Objects::nonNull).map(Card::name)
                .filter(text -> text != null && !text.isBlank())
                .findFirst()
                .or(() -> BriefingStopTypes.question(lead, runs, texts))
                .orElse(conversation.title());
            return new Picked(lead, stops.stream().map(Found::key).toList(), name, conversation.purpose() == ConversationPurpose.ROOM);
        }
    }
}
