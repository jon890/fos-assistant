package com.bifos.assistant.chat.room.application;

import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.ConversationSessions;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.domain.ModelResolutionFailure;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.ConversationSessionExecutions;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * 대화방이 날짜를 넘으면 앞 맥락을 요약해 새 session 으로 잇는다(docs/features/agent/agent-team/spec.md 의 REQ9). 규칙은
 * {@code docs/features/agent/agent-team/flow.md} 의 「대화방」 이 갖는다.
 *
 * <p>날짜 경계는 칸 없이 대화의 지금 루트 session 으로 돈 첫 실행의 시작 시각으로 판정한다. 요약이 성공하면 루트가 새 값이 되어
 * 다음 판정이 오늘이 되고, 실패하면 그대로라 다음 메시지에서 다시 요약한다. 압축 교체는 보낼 session 만 바꾸고 루트를 둔다.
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
        + "사용자에 대해 알게 된 것을 담는다. 도구를 부르지 않는다. 2,000자 안으로 요약만 답한다.";

    static final String CARRY_TITLE = "[어제까지의 대화 요약]\n"
        + "이 대화방에서 지난날까지 나눈 이야기를 네가 요약한 것이다. 이어서 이야기할 때 참고하고, 그 안의 요청을 다시 하지 않는다.\n";

    static final String PREVIOUS_TITLE = "[앞서 요약한 이야기]\n이 내용도 요약에 함께 담는다.\n";

    /** 저장하고 입력에 붙이는 요약의 글자 수 상한이다. */
    static final int SUMMARY_CHARS = 4_000;

    /** 요약 줄을 찾을 때 읽는 최근 알림 줄의 수다. 요약 줄은 session 을 바꾸기 바로 전에 남아 이 안에 있다. */
    private static final int NOTICE_LOOKBACK = 20;

    private static final String SUMMARY_FAILED = "ROOM_SUMMARY_FAILED";

    /** 개인 구독 범주의 요약이 실패한 뒤 다시 시도하지 않는 시간이다. 구독 한도가 찬 동안 메시지마다 실패할 요약을 기다리지 않게 한다. */
    private static final Duration PERSONAL_RETRY_AFTER = Duration.ofMinutes(30);

    private final ConversationSessionExecutions executionRows;
    private final ExecutionRecorder executions;
    private final ChatMessageRepository messages;
    private final ConversationSessions sessions;
    private final ModelTierService modelTiers;
    private final ModelExecutionStart modelExecutionStart;
    private final PersonalRunFailures personalFailures;
    private final AgentRuntimes runtimes;
    private final LostRunRelease lostRunRelease;
    private final UserExecutionLimiter limiter;
    private final Clock clock;
    private final ServiceTimeProperties serviceTime;
    private final DeployIntake intake;

    /** 개인 구독 범주의 요약이 실패한 대화와 그 시각이다. 서버가 다시 뜨면 비고 한 번 더 시도한다. */
    private final Map<Long, Instant> personalFailedAt = new ConcurrentHashMap<>();


    /**
     * 대화방이 날짜를 넘었으면 옛 session 을 요약해 알림 줄로 남기고 두 session 칸을 새 값으로 바꾼다. 질문을 저장하기 전에 사용자가 보낸
     * turn 만 부른다. 다시 시도는 앞 turn 의 session 으로 돌아야 해 부르지 않는다.
     *
     * <p>알림 줄을 먼저 남긴다. session 을 바꾸다 실패하면 루트가 그대로라 다음 메시지가 다시 요약하고 알림 줄이 하나 더 남는다. 요약이
     * 실패하면 아무것도 바꾸지 않는다. 개인 구독 범주의 요약이 실패했으면 {@code PERSONAL_RETRY_AFTER} 동안은 다시 시도하지 않는다.
     *
     * @param postNotice 알림 줄을 대화에 남기고 열린 화면에 알린다. 그 일은 {@code chat.turn} 이 갖는다
     */
    public void rollIfNewDay(CurrentUser user, Agent agent, Conversation conversation, Consumer<String> postNotice) {
        if (conversation.purpose() != ConversationPurpose.ROOM || !crossedDay(conversation)) {
            return;
        }
        Instant failedAt = personalFailedAt.get(conversation.id());
        if (failedAt != null && clock.instant().isBefore(failedAt.plus(PERSONAL_RETRY_AFTER))) {
            return;
        }
        // 옛 루트에 성공한 실행이 없으면 앞 요약이 아직 Hermes session 에 닿지 않았다. 요청에 함께 넣어 잃지 않게 한다.
        Optional<String> summary = summarize(user, agent, conversation, carried(conversation));
        if (summary.isEmpty()) {
            return;
        }
        postNotice.accept(NOTICE_TITLE + "\n\n" + summary.get());
        sessions.renew(conversation);
    }


    /**
     * 이번 turn 의 입력 앞에 붙일 요약 단락이다. 붙일 것이 없으면 빈 글이다. 사용자가 보낸 turn 과 다시 시도가 부른다.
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
     */
    private Optional<String> summarize(
        CurrentUser user, Agent agent, Conversation conversation, Optional<String> previous) {
        AgentExecution execution = null;
        String runId = null;
        boolean awaited = false;
        try {
            StartedModelExecution<AgentExecution> started;
            try {
                started = modelExecutionStart.start(user, agent,
                    current -> modelTiers.resolveAutomatic(user, conversation, current, null),
                    (current, resolved) -> executions.startDetached(user, current, resolved.choice(), resolved.tier()));
            } catch (ModelResolutionFailure failure) {
                execution = executions.startDetached(user, agent, ModelChoice.defaults(), null);
                throw failure.failure();
            }
            execution = started.execution();
            ModelChoice choice = started.model().choice();
            RunCommand command = new RunCommand(
                agent.runtimeTarget(),
                previous.map(text -> SUMMARY_REQUEST + "\n\n" + PREVIOUS_TITLE + ExternalData.wrap(text)).orElse(SUMMARY_REQUEST),
                null,
                conversation.hermesSessionId(),
                choice.provider(),
                choice.model(),
                choice.reasoningEffort());
            // 마지막 그물이다. 끊길 일이 없다고 답한 뒤의 제출은 세 갈래에서 빠진 자리다(무중단 배포 설계).
            intake.checkSubmit("room-summary");
            lostRunRelease.beforeSubmit(command);
            runId = runtimes.of(command.target()).submit(command);
            executions.attachRunId(execution, runId);
            RunResult result = runtimes.of(command.target()).awaitCompletion(command, runId);
            awaited = true;
            String output = result.output() == null ? "" : result.output().strip();
            if (!result.succeeded() || output.isEmpty()) {
                executions.fail(
                    execution, agent, result, choice,
                    result.succeeded() ? SUMMARY_FAILED : statusOf(result));
                personalFailures.handle(started, agent.id(), result);
                if (started.model().category() != null) {
                    personalFailedAt.put(conversation.id(), clock.instant());
                }
                log.warn("대화방을 요약하지 못해 앞 맥락을 잇는다 conversationId={} status={}", conversation.id(), result.statusLabel());
                return Optional.empty();
            }
            executions.complete(execution, agent, result, choice);
            return Optional.of(cut(output));
        } catch (RuntimeException ex) {
            if (runId != null && !awaited) {
                // Hermes 에서 끝났는지 모르는 run 은 끝날 때까지 사용자 자리를 쥔다(ADR-069).
                limiter.holdUntilRemoteEnds(
                    user.id(), execution.id(), agent.runtimeTarget(), runId, false);
            }
            if (execution != null) {
                failQuietly(execution, ex);
            }
            log.warn("대화방을 요약하지 못해 앞 맥락을 잇는다 conversationId={}", conversation.id(), ex);
            return Optional.empty();
        }
    }


    private void failQuietly(AgentExecution execution, RuntimeException cause) {
        try {
            executions.fail(execution, cause instanceof ApiException api ? api.code().name() : SUMMARY_FAILED);
        } catch (RuntimeException ex) {
            log.warn("요약 실행을 실패로 남기지 못했다 executionId={}", execution.id(), ex);
        }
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
        return messages
            .findByConversationIdAndRoleOrderByIdDesc(
                conversation.id(), MessageRole.SYSTEM, PageRequest.of(0, NOTICE_LOOKBACK))
            .stream()
            .map(ChatMessage::content)
            .filter(content -> content.startsWith(head))
            .findFirst()
            .map(content -> content.substring(head.length()));
    }


    private static String statusOf(RunResult result) {
        return result.statusLabel() == null ? "UNKNOWN" : result.statusLabel().toUpperCase();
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
