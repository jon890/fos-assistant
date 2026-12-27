package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 먼저 살펴보기 한 번이 도는 점검 자리를 만든다(ADR-20261203 / check-run-spot). 규칙은 {@code docs/features/proactive/proactive/flow.md}
 * 의 「점검 자리」 가 갖는다.
 *
 * <p>살펴보기마다 새 자리를 만들고 이어 쓰지 않는다. 다 쓴 자리는 {@code chat.purge} 의 정리기가 지운 것으로 적는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckConversations {

    static final String TITLE_PREFIX = "먼저 살펴보기 · ";

    private static final int TITLE_MAX_LENGTH = 200;

    private final ConversationRepository conversations;
    private final UserExecutionLimiter limiter;
    private final Clock clock;

    /**
     * 겹친 시작 판정과 자리 만들기, 그 뒤 일을 사용자와 에이전트마다 차례로 하게 하는 잠금이다. 단추를 두 번 눌러도 살펴보기가 둘 돌지 않게 한다.
     *
     * <p>메모리에 있어 서버 한 대를 전제로 한다. 잠금 안에서 DB 를 부르므로 {@code synchronized} 가 아니라
     * {@link ReentrantLock} 을 쓴다.
     */
    private final Map<Key, ReentrantLock> locks = new ConcurrentHashMap<>();


    private record Key(Long userId, Long agentId) {
    }


    /**
     * 사용자와 에이전트의 잠금 안에서 새 점검 자리를 만들고 {@code inLock} 을 부른다. 살펴보기 줄 저장처럼 다음 시작이 볼 기록은
     * {@code inLock} 안에서 남겨야 겹친 시작을 막는다.
     *
     * <p>자리를 만들기 전에 사용자 자리가 남았는지 본다(ADR-069). 거절된 요청마다 빈 자리가 남지 않게 하기 위해서다. {@code inLock} 이
     * 예외를 내면 자리를 어떻게 할지는 부르는 쪽이 정한다.
     *
     * @param running 그 사용자와 에이전트의 살펴보기가 지금 돌고 있다
     * @throws ApiException {@code CONVERSATION_BUSY}. 같은 사용자와 에이전트의 살펴보기가 돈다. {@code USER_BUSY}. 사용자 자리가 없다
     */
    public <T> T openSpot(CurrentUser user, Agent agent, BooleanSupplier running, Function<Conversation, T> inLock) {
        ReentrantLock lock = locks.computeIfAbsent(new Key(user.id(), agent.id()), key -> new ReentrantLock());
        lock.lock();
        try {
            if (running.getAsBoolean()) {
                throw new ApiException(ErrorCode.CONVERSATION_BUSY, "a proactive check of this agent is already running");
            }
            if (!limiter.hasTurnRoom(user.id())) {
                throw new ApiException(ErrorCode.USER_BUSY, "this user has reached the concurrent execution limit");
            }
            Conversation spot = conversations.save(
                Conversation.startedForCheckRun(user.id(), titleOf(agent), agent.id(), clock.instant()));
            return inLock.apply(spot);
        } finally {
            lock.unlock();
        }
    }


    /** 그 대화들 가운데 점검 종류가 아닌 것이 있는가. 살펴보기끼리는 서로 미루지 않게 점검 자리를 뺀다. */
    public boolean talking(List<Long> conversationIds) {
        return !conversationIds.isEmpty() && conversations.existsByIdInAndPurposeNotIn(conversationIds, ConversationPurpose.CHECKS);
    }


    /** 시작이 거절돼 방금 만든 점검 자리를 지운다. 지우다 실패하면 경고 로그만 남기고 부르는 쪽의 원래 예외를 가리지 않는다. */
    public void deleteCreated(Long conversationId) {
        try {
            conversations.deleteById(conversationId);
        } catch (RuntimeException ex) {
            log.warn("시작을 거절한 요청의 빈 점검 자리를 지우지 못했다 conversationId={}", conversationId, ex);
        }
    }


    /** 제목 칸의 길이를 넘으면 자른다. 자르는 자리가 두 글자로 된 문자의 가운데면 그 문자 앞에서 자른다. */
    private static String titleOf(Agent agent) {
        String title = TITLE_PREFIX + agent.name();
        if (title.length() <= TITLE_MAX_LENGTH) {
            return title;
        }
        int end = Character.isHighSurrogate(title.charAt(TITLE_MAX_LENGTH - 1)) ? TITLE_MAX_LENGTH - 1 : TITLE_MAX_LENGTH;
        return title.substring(0, end);
    }
}
