package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.OwnConversations;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.dto.StopActionState;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.dto.ResumeFound;
import com.bifos.assistant.task.application.dto.ResumeOutcome;
import com.bifos.assistant.task.application.dto.ResumeTarget;
import com.bifos.assistant.task.application.dto.ResumeVerdict;
import com.bifos.assistant.task.application.dto.Revisit;
import com.bifos.assistant.task.application.dto.RevisitState;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 브리핑 답의 [이어 하기] 가 짚은 일을 찾고, 그 일의 멈춤마다 지금 상태를 다시 판정한다(docs/features/proactive/resume-yesterday/design.md 의
 * 「이어 하기 API(PR2)」). 살아 있는 카드로 가거나, 다시 시킬 멈춤을 고르거나, 이미 풀린 까닭을 돌려준다.
 *
 * <p>{@link #unresumable} 은 열린 넘기기를 이어 갈 수 있는지 보려고 CDP 를 부르므로 트랜잭션 밖에서 부른다. 판정 {@link #judgeStored} 는
 * 데이터베이스만 읽어, 잠금 안에서 같은 {@code unresumable} 로 다시 부를 수 있다.
 */
@Service
@RequiredArgsConstructor
public class BriefingResumeJudge {

    /** 선택 카드의 열림 기한이다. 웹 {@code web/src/lib/ask-state.ts} 의 {@code ASK_OPEN_MS} 와 같다. */
    static final Duration ASK_OPEN = Duration.ofHours(24);
    /**
     * 다시 볼 때 읽는 줄의 시작을 멈춘 때보다 앞당기는 폭이다. 선택 카드의 멈춘 때는 답을 저장한 때라 같은 turn 의 플러그인 줄이 그보다 앞서고, 결과를 전한 답의
     * 카드는 맡긴 일의 줄이 더 앞선다. 그 줄을 읽어야 일하던 답의 카드로 판정한다. 브리핑의 기본 모으는 기간과 같다.
     */
    static final Duration SCAN_MARGIN = Duration.ofDays(7);
    static final String ACTION = "action:";
    /** 모음에 없는 멈춤을 다시 볼 때 멈춘 때로 삼는 앞 폭이다. 탭의 7일 창에 브리핑 기록을 보는 하루를 더한다. */
    private static final Duration SETTLED_SCAN = Duration.ofDays(8);
    /** 열쇠가 멈춘 때보다 앞당겨 보는 여유다. 브리핑 모으기의 기록 여유와 같다. */
    private static final Duration STOP_MARGIN = Duration.ofDays(1);
    private static final String ASK = "ask:";
    static final String QUESTION = "question:";
    private static final int VERSION_LIMIT = 50;

    private final ChatMessageRepository messages;
    private final OwnConversations conversations;
    private final ProactiveCheckRepository checks;
    private final BriefingStops stops;
    private final StoppedWorkReads works;


    /** 멈춤 하나를 나눈 갈래다. */
    private enum Branch {
        LIVE,
        RESEND,
        STOPPED,
        FINISHED,
        RUNNING
    }


    /**
     * 요청자의 기본 대화에 있는 브리핑 답과 그 답의 항목 하나를 찾는다. 다시 만든 답이면 첫 버전의 실행으로 브리핑 줄을 찾는다.
     *
     * @throws ApiException 요청자의 기본 대화 답이 아니거나 브리핑 답이 아니거나 그 항목이 없으면 {@code CONVERSATION_NOT_FOUND}. 남의 대화와 같은 답이다(rule-47)
     */
    @Transactional(readOnly = true)
    public ResumeFound find(CurrentUser user, Long messageId, String itemId) {
        ChatMessage message = messages.findById(messageId)
            .filter(found -> found.role() == MessageRole.ASSISTANT)
            .orElseThrow(BriefingResumeJudge::notFound);
        Conversation conversation = conversations.activeOf(user, List.of(message.conversationId())).get(message.conversationId());
        if (conversation == null || conversation.purpose() != ConversationPurpose.ROOM) {
            throw notFound();
        }
        Long executionId = firstVersion(message).executionId();
        if (executionId == null) {
            throw notFound();
        }
        ProactiveCheck check = checks.findByUserIdAndTriggerAndRootExecutionId(user.id(), CheckTrigger.BRIEFING, executionId)
            .orElseThrow(BriefingResumeJudge::notFound);
        ResumeItems items = check.resumeItems();
        ResumeItems.Item item = items == null ? null
            : items.items().stream().filter(candidate -> candidate.id().equals(itemId)).findFirst().orElse(null);
        if (item == null) {
            throw notFound();
        }
        return new ResumeFound(check.id(), conversation.id(), message.id(), item);
    }


    /** 그 사용자의 브리핑 답 메시지가 남은 브리핑 줄 번호다. 대기 글을 취소한 사건을 받아 표시를 비울 때 쓴다. */
    @Transactional(readOnly = true)
    public Optional<Long> checkIdOf(Long userId, Long messageId) {
        return messages.findById(messageId)
            .map(this::firstVersion)
            .map(ChatMessage::executionId)
            .flatMap(executionId -> checks.findByUserIdAndTriggerAndRootExecutionId(userId, CheckTrigger.BRIEFING, executionId))
            .map(ProactiveCheck::id);
    }


    /**
     * 다시 시키지 않은 열린 넘기기 가운데 지금 이어 갈 수 없는 것의 열쇠다. 연결과 남긴 탭을 보려고 CDP 를 부르므로 트랜잭션 밖에서 부른다. 잠금 안에서 다시 판정할
     * 때는 이 결과를 그대로 넘긴다.
     */
    public Set<String> unresumable(CurrentUser user, ResumeItems.Item item) {
        List<String> pending = item.stops().stream().filter(key -> !item.released().contains(key)).toList();
        return works.states(user.id(), actionIds(pending)).stream()
            .filter(state -> state.need() != null && state.handoffClosedAt() == null)
            .filter(state -> !works.resumable(state.publicId()))
            .map(state -> ACTION + state.publicId())
            .collect(Collectors.toSet());
    }


    /**
     * 데이터베이스만 읽고 판정한다. 대표 멈춤을 먼저 보고 나머지는 열쇠 순서로 본다. 살아 있는 카드가 있으면 맨 위의 것으로 간다. 없으면 다시 시킬 멈춤을 고른다.
     * 그것도 없으면 그만둠, 끝남, 이어 가는 중 순으로 까닭을 고른다.
     *
     * @param unresumable 이어 갈 수 없다고 이미 본 열린 넘기기의 열쇠
     */
    public ResumeVerdict judgeStored(CurrentUser user, ResumeFound found, Instant now, Set<String> unresumable) {
        return judgeStored(user, found.item(), now, unresumable);
    }


    /** {@link #judgeStored(CurrentUser, ResumeFound, Instant, Set)} 와 같되 일만 받는다. 할 일 보드 대기 카드처럼 브리핑 답이 없는 일을 판정한다. */
    public ResumeVerdict judgeStored(CurrentUser user, ResumeItems.Item item, Instant now, Set<String> unresumable) {
        if (item.resumedAt() != null) {
            return ResumeVerdict.of(ResumeOutcome.ALREADY_RUNNING);
        }
        Map<String, Revisit> revisits = stops.revisit(user, item.stops(), item.stoppedAt().minus(SCAN_MARGIN), item.conversationId());
        Map<UUID, StopActionState> states = works.states(user.id(), actionIds(item.stops())).stream()
            .collect(Collectors.toMap(StopActionState::publicId, Function.identity()));
        ResumeTarget live = null;
        List<String> resend = new ArrayList<>();
        Set<Branch> branches = new HashSet<>();
        for (String key : ordered(item)) {
            Revisit revisit = revisits.get(key);
            Branch branch = item.released().contains(key) ? Branch.RESEND : branch(key, revisit, states, unresumable, now);
            if (branch == Branch.LIVE && live == null) {
                live = target(key, revisit, states);
            } else if (branch == Branch.RESEND) {
                resend.add(key);
            }
            branches.add(branch);
        }
        if (live != null) {
            return new ResumeVerdict(ResumeOutcome.LIVE, live, List.of(), null);
        }
        if (!resend.isEmpty()) {
            Revisit named = ordered(item).stream().map(revisits::get)
                .filter(revisit -> revisit != null && revisit.questionMessageId() != null)
                .findFirst()
                .orElse(null);
            return new ResumeVerdict(null, null, resend, named);
        }
        return ResumeVerdict.of(branches.contains(Branch.STOPPED) ? ResumeOutcome.STOPPED
            : branches.contains(Branch.FINISHED) ? ResumeOutcome.FINISHED : ResumeOutcome.ALREADY_RUNNING);
    }


    /**
     * 모음에 없는 멈춤 하나의 풀린 까닭이다(docs/features/agent/task-catalog/design.md 의 「이어 하기(PR3)」 1번). 숨겼거나 다른 곳에서 다시 시켰거나 이미 풀린
     * 멈춤이라 다시 시키지도 카드로 가지도 않는다. 그만둔 일은 {@code STOPPED}, 끝난 일은 {@code FINISHED}, 그 밖은 {@code ALREADY_RUNNING} 이다. CDP 를
     * 부르지 않는다.
     *
     * @param conversationId 요청자의 기록에서 찾은 그 멈춤의 대화
     * @param stoppedAt 그 열쇠가 멈춘 때. 모르면 null 이다. 고정 폭보다 이르면 그때에서 하루 앞부터 본다(docs/features/agent/task-catalog/design.md 의
     * 「보드 대기 카드의 이어 하기(PR7)」 5번)
     */
    public ResumeOutcome settledOutcome(CurrentUser user, String key, Long conversationId, Instant now, Instant stoppedAt) {
        Instant from = now.minus(SETTLED_SCAN);
        if (stoppedAt != null && stoppedAt.minus(STOP_MARGIN).isBefore(from)) {
            from = stoppedAt.minus(STOP_MARGIN);
        }
        ResumeItems.Item item = new ResumeItems.Item(key, List.of(key), key, conversationId, null, from, null, List.of());
        ResumeOutcome outcome = judgeStored(user, item, now, Set.of()).outcome();
        return outcome == ResumeOutcome.STOPPED || outcome == ResumeOutcome.FINISHED ? outcome : ResumeOutcome.ALREADY_RUNNING;
    }


    /** 멈춤 열쇠 가운데 승인과 넘기기 줄의 공개 번호다. */
    static List<UUID> actionIds(Collection<String> keys) {
        return keys.stream().filter(key -> key.startsWith(ACTION)).map(key -> UUID.fromString(key.substring(ACTION.length()))).toList();
    }


    private static List<String> ordered(ResumeItems.Item item) {
        return Stream.concat(Stream.of(item.lead()), item.stops().stream().filter(key -> !key.equals(item.lead())))
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    }


    private static Branch branch(String key, Revisit revisit, Map<UUID, StopActionState> states, Set<String> unresumable, Instant now) {
        if (revisit != null && revisit.state() != RevisitState.OPEN) {
            return switch (revisit.state()) {
                case CONVERSATION_GONE, CARD_STOPPED -> Branch.STOPPED;
                case FAILED, UNATTENDED, LATER_SUCCEEDED -> Branch.FINISHED;
                case RUNNING, ANSWERED, EXPIRED_CONTINUED, LOGIN_BLOCKED, RELEASED_CONTINUED, OPEN -> Branch.RUNNING;
            };
        }
        if (key.startsWith(ACTION)) {
            StopActionState state = states.get(UUID.fromString(key.substring(ACTION.length())));
            return state == null ? Branch.FINISHED : action(key, state, unresumable, now);
        }
        if (revisit == null) {
            return Branch.FINISHED;
        }
        if (key.startsWith(ASK)) {
            boolean fresh = revisit.at() != null && now.isBefore(revisit.at().plus(ASK_OPEN));
            return revisit.defaultChat() && fresh ? Branch.LIVE : Branch.RESEND;
        }
        return key.startsWith(QUESTION) ? Branch.LIVE : Branch.FINISHED;
    }


    private static Branch action(String key, StopActionState state, Set<String> unresumable, Instant now) {
        if (state.need() != null) {
            if (state.handoffClosedAt() == null) {
                return unresumable.contains(key) ? Branch.RESEND : Branch.LIVE;
            }
            // 다시 열었거나 이어 간 만료된 로그인은 앞에서 풀린 까닭으로 갈렸다
            return state.handoffOutcome() == HandoffOutcome.UNAVAILABLE || state.handoffOutcome() == HandoffOutcome.LOGIN_EXPIRED ? Branch.RESEND
                : state.handoffOutcome() == HandoffOutcome.STOPPED ? Branch.STOPPED
                    // 대화가 넘어가 이어 가지 않고 닫은 로그인 카드는 이어 갈 일이 없다
                    : state.handoffOutcome() == HandoffOutcome.MOVED_ON ? Branch.FINISHED : Branch.RUNNING;
        }
        if (state.status() == null) {
            return Branch.FINISHED;
        }
        return switch (state.status()) {
            case PENDING -> state.expiresAt() != null && state.expiresAt().isAfter(now) ? Branch.LIVE : Branch.RESEND;
            case UNKNOWN -> state.acknowledgedAt() == null ? Branch.LIVE : Branch.FINISHED;
            case EXPIRED -> Branch.RESEND;
            case REJECTED -> Branch.STOPPED;
            case EXECUTING, WAITING, SUCCEEDED, FAILED -> Branch.RUNNING;
        };
    }


    private static ResumeTarget target(String key, Revisit revisit, Map<UUID, StopActionState> states) {
        boolean defaultChat = revisit != null && revisit.defaultChat();
        if (key.startsWith(ACTION)) {
            StopActionState state = states.get(UUID.fromString(key.substring(ACTION.length())));
            String kind = state.need() != null ? "handoff" : "approval";
            return new ResumeTarget(kind, state.publicId().toString(), null, null, state.conversationId(), defaultChat);
        }
        if (key.startsWith(ASK)) {
            return new ResumeTarget("ask", null, Long.valueOf(key.substring(ASK.length())), revisit.askIndex(), revisit.conversationId(),
                defaultChat);
        }
        return new ResumeTarget("question", key.substring(QUESTION.length()), null, null, revisit.conversationId(), defaultChat);
    }


    /** 다시 만든 답이면 처음 버전까지 따라간다. 브리핑 줄은 첫 버전의 실행이 루트다. */
    ChatMessage firstVersion(ChatMessage message) {
        ChatMessage first = message;
        for (int step = 0; step < VERSION_LIMIT && first.replacesMessageId() != null; step++) {
            ChatMessage previous = messages.findById(first.replacesMessageId()).orElse(null);
            if (previous == null || !Objects.equals(previous.conversationId(), message.conversationId())) {
                break;
            }
            first = previous;
        }
        return first;
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }
}
