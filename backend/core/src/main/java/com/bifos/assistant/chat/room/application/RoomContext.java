package com.bifos.assistant.chat.room.application;

import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.ConversationSessions;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.domain.ModelResolutionFailure;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.room.application.support.RoomTalkDates;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.responsetime.domain.PrepPart;
import com.bifos.assistant.usage.responsetime.domain.PrepTimer;
import com.bifos.assistant.usage.execution.infra.repository.ConversationSessionExecutions;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import com.bifos.assistant.usage.execution.application.ModelAskRuns;
import com.bifos.assistant.usage.execution.application.dto.ModelAsk;
import com.bifos.assistant.usage.execution.application.dto.UnfinishedRun;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 대화방이 날짜를 넘으면 앞 맥락을 요약해 새 session 으로 잇는다(docs/features/agent/agent-team/spec.md 의 REQ9). 규칙은
 * {@code docs/features/agent/agent-team/flow.md} 의 「대화방」 이 갖는다.
 *
 * <p>날짜 경계는 칸 없이 대화의 지금 루트 session 으로 돈 첫 실행의 시작 시각으로 판정한다. 요약이 성공하면 루트가 새 값이 되어
 * 다음 판정이 오늘이 되고, 실패하면 그대로라 다음 메시지에서 다시 요약한다. 압축 교체는 보낼 session 만 바꾸고 루트를 둔다.
 *
 * <p>자정 뒤의 예약 작업이 먼저 넘겨 두고, 넘기지 못한 방은 첫 메시지가 넘긴다(docs/features/chat/single-chat-ui/design.md 의 「어제 요약 미리
 * 만들기」).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RoomContext {

    /** 요약 알림 줄의 첫 줄이다. 화면의 {@code web/src/lib/room.ts} 가 같은 글로 요약 줄을 가린다. */
    public static final String NOTICE_TITLE = "어제까지 이야기를 요약해 이어요";

    /** 요약 실행의 입력 첫 줄이다. 가짜 Hermes 가 이 표지를 보고 답을 고른다. */
    static final String SUMMARY_MARK = "[대화 요약 요청]";

    static final String SUMMARY_REQUEST = SUMMARY_MARK + "\n"
        + "지금까지 이 대화에서 나눈 이야기를 다음 날 이어 갈 수 있게 요약한다. 사용자의 요청과 결정, 진행 중인 일과 약속, "
        + "사용자에 대해 알게 된 것을 담는다. 끝낸 일에는 그 일을 한 날짜를, "
        + "남은 일과 맡긴 일에는 부탁받거나 남긴 날짜를 함께 적고, 기한이 있으면 따로 적는다. 도구를 부르지 않는다. 2,000자 안으로 요약만 답한다.";

    static final String CARRY_TITLE = "[어제까지의 대화 요약]\n"
        + "이 대화방에서 지난날까지 나눈 이야기를 네가 요약한 것이다. 이어서 이야기할 때 참고하고, 그 안의 요청을 다시 하지 않는다.\n";

    static final String PREVIOUS_TITLE = "[앞서 요약한 이야기]\n이 내용도 요약에 함께 담는다.\n";

    /** 저장하고 입력에 붙이는 요약의 글자 수 상한이다. */
    static final int SUMMARY_CHARS = 4_000;

    /** 요약 줄을 찾을 때 한 번에 읽는 알림 줄의 수다. 요약을 미리 만든 뒤 첫 메시지까지 알림 줄이 쌓일 수 있어 찾을 때까지 이어 읽는다. */
    private static final int NOTICE_PAGE = 20;

    private static final String SUMMARY_FAILED = "ROOM_SUMMARY_FAILED";

    private final ConversationSessionExecutions executionRows;
    private final ExecutionRecorder executions;
    private final ChatMessageRepository messages;
    private final ConversationSessions sessions;
    private final ExecutionQuestions questions;
    private final ModelTierService modelTiers;
    private final ModelExecutionStart modelExecutionStart;
    private final PersonalRunFailures personalFailures;
    private final ModelAskRuns asks;
    private final LostRunRelease lostRunRelease;
    private final Clock clock;
    private final ServiceTimeProperties serviceTime;
    private final DeployIntake intake;
    private final TransactionTemplate transactions;


    /** 자정 뒤의 예약 작업이 연다. 하루 한도를 판정한 turn 이 없다. */
    public void rollIfNewDay(CurrentUser user, Agent agent, Conversation conversation, boolean evaluation, Consumer<ChatMessage> publish) {
        rollIfNewDay(user, agent, conversation, evaluation, null, publish);
    }


    /**
     * 대화방이 날짜를 넘었으면 옛 session 을 요약해 알림 줄로 남기고 두 session 칸을 새 값으로 바꾼다. 질문을 저장하기 전에 사용자가 보낸
     * turn 과 자정 뒤의 예약 작업이 부른다. 다시 시도는 날을 새로 넘기지 않아 부르지 않는다. 부르는 쪽이 그 대화의 turn 잠금을 쥐고, 잠금을 잡은 뒤에 읽었거나
     * {@link #refresh} 한 대화를 넘긴다.
     *
     * <p>알림 줄 저장과 session 바꾸기는 한 트랜잭션이고, 루트가 요약한 session 그대로일 때만 한다. 그 사이 다른 쪽이 먼저 넘겼으면 이 요약을
     * 버리고 저장된 session 을 따른다. 요약이 실패하면 아무것도 바꾸지 않는다.
     *
     * @param evaluation 품질 평가가 연 turn 이 부른다. 요약 실행도 평가로 적어 하루 한도에서 뺀다
     * @param quota 이 요약을 부른 turn 의 하루 한도 판정. 그 turn 이 자기 구독으로 넘어갔으면 요약도 그 구독으로 돈다. 없으면 null 이다
     * @param publish 저장한 알림 줄을 열린 화면에 알린다. 그 일은 {@code chat.turn} 이 갖는다
     */
    public void rollIfNewDay(
        CurrentUser user, Agent agent, Conversation conversation, boolean evaluation, SharedQuotaDecision quota, Consumer<ChatMessage> publish) {
        if (conversation.purpose() != ConversationPurpose.ROOM || !crossedDay(conversation)) {
            return;
        }
        // 옛 루트에 성공한 실행이 없으면 앞 요약이 아직 Hermes session 에 닿지 않았다. 요청에 함께 넣어 잃지 않게 한다.
        Optional<String> previous = carried(conversation);
        Optional<String> summary = PrepTimer.timed(PrepPart.SUMMARY, () -> summarize(user, agent, conversation, previous, evaluation, quota));
        if (summary.isEmpty()) {
            return;
        }
        ChatMessage notice = transactions.execute(status -> sessions.replaceIfRootUnchanged(conversation)
            ? messages.save(ChatMessage.fromSystem(conversation.id(), NOTICE_TITLE + "\n\n" + summary.get(), clock.instant()))
            : null);
        sessions.refresh(conversation);
        if (notice == null) {
            log.info("다른 쪽이 대화방의 날을 먼저 넘겨 이 요약을 버린다 conversationId={}", conversation.id());
            return;
        }
        publish.accept(notice);
    }


    /**
     * 대화방이면 저장된 session 을 다시 읽어 옮긴다. turn 은 잠금을 잡기 전에 대화를 읽으므로, 그 사이 예약 작업이 날을 넘겼으면 옛 session 을 들고 있다.
     */
    public void refresh(Conversation conversation) {
        if (conversation.purpose() == ConversationPurpose.ROOM) {
            sessions.refresh(conversation);
        }
    }


    /**
     * 이번 turn 의 입력 앞에 붙일 요약 단락이다. 붙일 것이 없으면 빈 글이다. 모든 turn 이 부른다. 요약을 미리 만들면 새 session 의 첫 turn 이
     * 맡긴 결과를 전하는 자동 turn 일 수 있고, 그 turn 이 요약 없이 성공하면 요약이 session 에 들어가지 못한다.
     *
     * <p>요약은 새 루트 session 에 성공한 실행이 생길 때까지 붙인다. 요약을 붙인 turn 이 실패해도 다음 turn 이나 「다시 시도」(다시
     * 만들기)가 다시 붙인다.
     */
    public String carriedLead(Conversation conversation) {
        if (conversation.purpose() != ConversationPurpose.ROOM) {
            return "";
        }
        return carried(conversation).map(RoomContext::render).orElse("");
    }


    /**
     * 기본 대화의 지금 루트 session 이 시작된 시각이다. 그 session 으로 돈 첫 루트 실행의 시작 시각과, 루트 실행이 이은 첫 질문의 저장 시각
     * 가운데 이른 것이다. 질문은 실행보다 먼저 저장되고 그 질문이 집은 답장도 그 session 의 입력이다. 기본 대화가 아니거나 루트 session 이
     * 없거나 그 실행이 없으면 비어 있다. 날이 바뀌면 새 session 이라 앞 session 의 도구 결과는 Hermes 이력으로 이어지지 않는다. 기억
     * 판정이 이 시각부터 본다.
     */
    public Optional<Instant> sessionStartedAt(Conversation conversation) {
        String root = conversation.hermesRootSessionId();
        if (conversation.purpose() != ConversationPurpose.ROOM || root == null) {
            return Optional.empty();
        }
        return startedAt(conversation.id(), root);
    }


    /**
     * 기본 대화의 바로 앞 루트 session 이 시작된 시각이다. 지금 session 이 시작하기 직전의 루트 실행이 쓴 session 이고, 시작 시각은
     * {@link #sessionStartedAt} 과 같은 방법으로 읽는다. 날이 바뀌면 앞 session 의 요약이 새 session 의 입력에 붙어 그날 내내 이어지므로,
     * 할 일 판정이 이 시각부터 바깥 글을 본다(follow-up-confirm-card 스펙 DECISION16). 기본 대화가 아니거나 지금 session 의 시작이나 앞
     * session 을 찾지 못하면 비어 있다. 비면 부르는 쪽은 대화 전체를 본다.
     */
    public Optional<Instant> previousSessionStartedAt(Conversation conversation) {
        Optional<Instant> current = sessionStartedAt(conversation);
        if (current.isEmpty()) {
            return Optional.empty();
        }
        return executionRows
            .findRootSessionsBefore(conversation.id(), conversation.hermesRootSessionId(), current.get(), PageRequest.of(0, 1))
            .stream()
            .findFirst()
            .flatMap(previous -> startedAt(conversation.id(), previous));
    }


    /** 그 대화에서 그 루트 session 이 시작된 시각이다. 첫 루트 실행과 그 실행들이 이은 첫 질문 가운데 이른 것이다. 실행이 없으면 비어 있다. */
    private Optional<Instant> startedAt(Long conversationId, String session) {
        Instant firstRun = executionRows.findFirstRootStartedAt(conversationId, session);
        if (firstRun == null) {
            return Optional.empty();
        }
        Long firstQuestion = executionRows.findFirstRootQuestionMessageId(conversationId, session);
        Instant asked = firstQuestion == null
            ? null
            : messages.findById(firstQuestion).map(ChatMessage::createdAt).orElse(null);
        return Optional.of(asked != null && asked.isBefore(firstRun) ? asked : firstRun);
    }


    /** 지금 루트 session 으로 돈 첫 실행이 오늘(서비스 시간대)보다 앞 날짜인가. 실행이 없으면 넘지 않았다. */
    private boolean crossedDay(Conversation conversation) {
        String root = conversation.hermesRootSessionId();
        if (root == null || conversation.hermesSessionId() == null) {
            return false;
        }
        Instant first = executionRows.findFirstRootStartedAt(conversation.id(), root);
        return first != null && dateOf(first).isBefore(dateOf(clock.instant()));
    }


    private LocalDate dateOf(Instant at) {
        return at.atZone(serviceTime.zone()).toLocalDate();
    }


    /**
     * 옛 session 에 요약 요청을 보내고 답을 돌려준다. 실패하면 비어 있다.
     *
     * <p>대화 밖 실행으로 남긴다. 대화에 질문 없는 루트 실행이 생기면 그 대화에서 남긴 기억에 늘 바깥 글 표시가
     * 붙기 때문이다(ADR-20261204 / memory-auto-save). 대화의 에이전트로 돌고 범주와 단계는 사람 없는 실행과 같다(Claude 구독 스펙 REQ18).
     * 한도 때문에 자기 구독으로 넘어간 turn 의 요약만 그 구독으로 돈다.
     */
    private Optional<String> summarize(
        CurrentUser user, Agent agent, Conversation conversation, Optional<String> previous, boolean evaluation, SharedQuotaDecision quota) {
        AgentExecution execution = null;
        try {
            StartedModelExecution<AgentExecution> started;
            try {
                started = modelExecutionStart.start(user, agent, evaluation ? StartKind.EVALUATION : StartKind.PART_OF_RUN,
                    current -> quota != null && quota.switched()
                        ? modelTiers.resolveFollowed(user, current, new CategoryChoice(quota.model().category(), quota.model().tier()))
                        : modelTiers.resolveAutomatic(user, conversation, current, null),
                    (current, resolved, scope) -> executions.startDetached(user, current, resolved.choice(), resolved.tier(), scope));
            } catch (ModelResolutionFailure failure) {
                execution = executions.startDetached(user, agent, ModelChoice.defaults(), null, null);
                throw failure.failure();
            }
            execution = started.execution();
            ModelChoice choice = started.model().choice();
            RunCommand command = new RunCommand(
                agent.runtimeTarget(),
                summaryInput(conversation, previous),
                null,
                conversation.hermesSessionId(),
                choice.provider(),
                choice.model(),
                choice.reasoningEffort());
            // 마지막 그물이다. 끊길 일이 없다고 답한 뒤의 제출은 세 갈래에서 빠진 자리다(무중단 배포 설계).
            intake.checkSubmit("room-summary");
            lostRunRelease.beforeSubmit(command);
            // Hermes 에서 끝났는지 모르는 run 은 끝날 때까지 사용자 자리를 쥔다(ADR-069).
            RunResult result = asks.run(new ModelAsk(execution, command, RunWait.CONVERSATION, UnfinishedRun.HOLD_SLOT));
            String output = result.output() == null ? "" : result.output().strip();
            if (!result.succeeded() || output.isEmpty()) {
                executions.fail(
                    execution, agent, result, choice,
                    result.succeeded() ? SUMMARY_FAILED : ModelAskRuns.failureCode(result));
                personalFailures.handle(started, agent.id(), execution.id(), result);
                log.warn("대화방을 요약하지 못해 앞 맥락을 잇는다 conversationId={} status={}", conversation.id(), result.statusLabel());
                return Optional.empty();
            }
            executions.complete(execution, agent, result, choice);
            return Optional.of(cut(output));
        } catch (RuntimeException ex) {
            if (execution != null) {
                asks.failQuietly(execution, ex instanceof ApiException api ? api.code().name() : SUMMARY_FAILED);
            }
            log.warn("대화방을 요약하지 못해 앞 맥락을 잇는다 conversationId={}", conversation.id(), ex);
            return Optional.empty();
        }
    }


    /** 요약 실행의 입력이다. 요청과 글을 나눈 날짜, 아직 session 에 닿지 않은 앞 요약 차례다. */
    private String summaryInput(Conversation conversation, Optional<String> previous) {
        List<ChatMessage> talked = sessionStartedAt(conversation)
            .map(since -> talkedMessages(conversation.id(), conversation.hermesRootSessionId(), since))
            .orElse(List.of());
        String request = SUMMARY_REQUEST + "\n\n" + RoomTalkDates.section(talked, clock.instant(), serviceTime.zone());
        return previous.map(text -> request + "\n\n" + PREVIOUS_TITLE + ExternalData.wrap(text)).orElse(request);
    }


    /**
     * 그 루트 session 의 글이다. session 이 시작한 시각부터의 글에, 그보다 먼저 저장해 두고 기다리다가 이 session 의 실행이 가져간 말풍선을 앞에
     * 더한다. 자정을 넘겨 기다린 글은 쓴 날짜로 남는다.
     *
     * <p>다음 차례로 넘긴 말풍선({@code CARRIED_OVER})은 실행이 가져간 것만 센다. 아직 대기 줄에 있거나 사용자가 취소한 글은 가져간 실행이 없다.
     * 대기 줄을 읽지 않으므로 저장값이 깨져도 요약은 이어진다.
     */
    private List<ChatMessage> talkedMessages(Long conversationId, String root, Instant since) {
        long before = messages.findFirstByConversationIdAndCreatedAtLessThanOrderByIdDesc(conversationId, since).map(ChatMessage::id).orElse(0L);
        List<ChatMessage> found = messages.findByConversationIdAndIdGreaterThanEqualOrderByIdAsc(conversationId, before + 1);
        Set<Long> taken = takenMessageIds(conversationId, root);
        Set<Long> foundIds = found.stream().map(ChatMessage::id).collect(Collectors.toSet());
        Stream<ChatMessage> waited = messages.findAllById(taken.stream().filter(id -> !foundIds.contains(id)).toList())
            .stream()
            .filter(message -> message.steerState() != null)
            .sorted(Comparator.comparing(ChatMessage::id));
        Stream<ChatMessage> read = found.stream()
            .filter(message -> message.steerState() != SteerState.CARRIED_OVER || taken.contains(message.id()));
        return Stream.concat(waited, read).toList();
    }


    /** 그 session 의 루트 실행이 가져간 메시지의 번호다. 실행에 이은 질문과, 함께 넘어온 말풍선이다. */
    private Set<Long> takenMessageIds(Long conversationId, String root) {
        List<AgentExecution> runs = executionRows.findByConversationIdAndHermesSessionIdAndParentExecutionIdIsNull(conversationId, root);
        if (runs.isEmpty()) {
            return Set.of();
        }
        return Stream
            .concat(
                runs.stream().map(AgentExecution::questionMessageId).filter(Objects::nonNull),
                questions.carriedInto(runs.stream().map(AgentExecution::id).toList()).stream())
            .collect(Collectors.toSet());
    }


    /** 새 루트 session 에 성공한 실행이 아직 없으면 그 session 을 연 요약이다. 없으면 비어 있다. */
    private Optional<String> carried(Conversation conversation) {
        String root = conversation.hermesRootSessionId();
        if (root == null
            || executionRows.existsByHermesSessionIdAndConversationIdAndStatus(
                root, conversation.id(), ExecutionStatus.SUCCEEDED)) {
            return Optional.empty();
        }
        String head = NOTICE_TITLE + "\n\n";
        for (int page = 0;; page++) {
            // 읽는 사이 새 줄이 들어오면 뒤로 밀려 같은 줄을 두 번 볼 뿐 빠뜨리지 않는다. 본문이 암호화될 수 있어 읽은 뒤 머리를 본다
            List<String> contents = messages
                .findByConversationIdAndRoleOrderByIdDesc(conversation.id(), MessageRole.SYSTEM, PageRequest.of(page, NOTICE_PAGE))
                .stream()
                .map(ChatMessage::content)
                .toList();
            Optional<String> found = contents.stream().filter(content -> content.startsWith(head)).findFirst();
            if (found.isPresent() || contents.size() < NOTICE_PAGE) {
                return found.map(content -> content.substring(head.length()));
            }
        }
    }


    private static String render(String summary) {
        return CARRY_TITLE + ExternalData.wrap(summary) + "\n\n";
    }


    /** 상한을 넘으면 자른다. 자르는 자리가 두 글자로 된 문자의 가운데면 그 문자 앞에서 자른다. */
    private static String cut(String text) {
        if (text.length() <= SUMMARY_CHARS) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(SUMMARY_CHARS - 1)) ? SUMMARY_CHARS - 1 : SUMMARY_CHARS;
        return text.substring(0, end);
    }
}
