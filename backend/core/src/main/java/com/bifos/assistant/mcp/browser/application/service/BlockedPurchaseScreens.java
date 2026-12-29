package com.bifos.assistant.mcp.browser.application.service;

import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.application.service.FirstRequests;
import com.bifos.assistant.mcp.browser.application.support.TakeoverJudge;
import com.bifos.assistant.mcp.browser.application.dto.TakeoverVerdict;
import com.bifos.assistant.mcp.browser.application.dto.TakeoverWords;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.port.BlockedPurchases;
import com.bifos.assistant.orchestration.subtask.application.service.DelegatedRequests;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 구매 단추를 확인하지 못해 막은 화면을 탭마다 하나 기억한다. 사람이 대신 누르면 모르는 사이 결제할 수 있어, 비서가 진행할 수 없다며 그 화면을 넘기지 못하게 한다.
 *
 * <p>막은 그대로인 것이 확실할 때만 막힌 화면으로 본다. 그 뒤 조작이 하나라도 성공했거나, 화면이 옮겨 갔거나, 사람이 브라우저를 받아 갔거나, 사용자가 새로 부탁했으면 아니다.
 * 막은 담당과 그 결과를 받아 답하는 비서는 실행의 뿌리가 달라, 뿌리를 연 질문으로 같은 부탁인지 본다. 결과를 전하는 차례는 질문 없이 열리므로 같은 부탁으로 본다. 서버가 다시
 * 뜨면 비운다.
 *
 * <p>맡은 일마다 구매 단추를 막은 채인지도 따로 기억한다. 화면의 기록은 다른 조작이 성공하면 지우지만, 그 일이 구매 단추를 누르지 못한 것은 그대로라 결과를 전할 때 쓴다.
 */
@Component
@RequiredArgsConstructor
public class BlockedPurchaseScreens implements BlockedPurchases {
    /** 기억하는 화면 수다. 넘으면 오래된 것부터 비운다. */
    private static final int LIMIT = 1024;
    /** 판단에 넣는 대화의 글 수다. 나중 글이 뜻을 정하므로 최근 것부터 센다. */
    private static final int WRITTEN_LIMIT = 10;
    private final ExecutionQuestions questions;
    private final FirstRequests requests;
    private final TypedMessages typed;
    private final DelegatedAsks asks;
    private final DelegatedRequests delegated;
    private final PurchasePreparationGrants choices;
    private final TakeoverJudge takeovers;
    private final Clock clock;
    private final Map<Tab, Blocked> screens = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Tab, Blocked> eldest) {
            return size() > LIMIT;
        }
    };
    /** 구매 단추를 막은 하위 작업과 그 사용자다. {@code screens} 와 같은 잠금으로 다룬다. */
    private final Map<Long, Long> subtasks = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Long> eldest) {
            return size() > LIMIT;
        }
    };


    private record Tab(Long userId, String id) {
    }

    /**
     * @param page 주소의 해시. 원문은 남기지 않는다
     * @param since 이 대화에서 이 화면을 처음 막은 시각. 되풀이해 막아도 그대로라, 그 사이 사용자가 보낸 글을 놓치지 않는다
     * @param subtaskId 막힌 하위 작업. 하위 작업이 아닌 실행이면 null 이다
     * @param released 막은 뒤 다른 조작이 성공했거나 새 질문으로 연 차례가 읽었는가. 막힌 화면으로 보지 않되, 같은 단추를 또 막으면 처음 막은 시각을 이어 쓰게 남긴다
     */
    private record Blocked(String page, Ask ask, Instant since, Long subtaskId, boolean released) {
        private Blocked release() {
            return new Blocked(page, ask, since, subtaskId, true);
        }
    }

    /** @param question 실행의 뿌리를 연 사용자 글. 맡긴 일의 결과를 전하는 차례처럼 질문 없이 열렸으면 null 이다 */
    private record Ask(Long conversationId, Long question) {
        /** 막은 부탁 {@code before} 를 그대로 이어 가는가. 그 사이 사용자가 다른 말을 했어도 새 질문으로 연 차례가 아니면 이어 가는 것이다. */
        private boolean continues(Ask before) {
            return Objects.equals(conversationId, before.conversationId()) && (question == null || question.equals(before.question()));
        }


        /** 막은 부탁 뒤에 같은 대화의 새 질문으로 연 차례인가. 다른 대화의 일은 이 부탁을 끝내지 않는다. */
        private boolean renews(Ask before) {
            return Objects.equals(conversationId, before.conversationId()) && !continues(before);
        }
    }


    public void block(McpCaller caller, ScreenRead screen) {
        Long subtaskId = caller.originExecution().subtaskId();
        Blocked blocked = new Blocked(page(screen), ask(caller), clock.instant(), subtaskId, false);
        synchronized (screens) {
            screens.merge(tab(caller, screen.tabId()), blocked, (before, now) -> before.page().equals(now.page())
                && Objects.equals(before.ask().conversationId(), now.ask().conversationId()) ? new Blocked(now.page(), now.ask(), before.since(), now.subtaskId(), false) : now);
            if (subtaskId != null) {
                subtasks.put(subtaskId, caller.user().id());
            }
        }
    }


    /** 같은 부탁에서 막은 화면 그대로인가. */
    public boolean blocked(McpCaller caller, ScreenRead screen) {
        Blocked blocked;
        synchronized (screens) {
            blocked = screens.get(tab(caller, screen.tabId()));
        }
        return blocked != null && !blocked.released() && blocked.page().equals(page(screen)) && ask(caller).continues(blocked.ask());
    }


    /** 막은 뒤 사용자가 대화의 글이나 막힌 일의 질문 카드에서 직접 하겠다고 했는가. 말의 뜻은 판단 모델이 정한다. */
    public TakeoverVerdict userSpokeSince(McpCaller caller, String tabId) {
        Blocked blocked;
        synchronized (screens) {
            blocked = screens.get(tab(caller, tabId));
        }
        if (blocked == null || blocked.ask().conversationId() == null) {
            return TakeoverVerdict.NO;
        }
        return takesOver(caller, blocked.ask().conversationId(), blocked.subtaskId(), blocked.since());
    }


    /**
     * 지금 일을 부탁한 글부터, 사용자가 대화의 글이나 이 일의 질문 카드에서 구매 화면을 직접 하겠다고 했는가. 본인 인증 같은 카드를 마친 뒤 이어 간 실행이면 처음 부탁부터 본다.
     * 스킬로 맡긴 일은 이어 간 실행이 맡긴 글과 이어져 있지 않아 그 일에 적힌 글부터 본다. 사람의 글로 연 부탁이 아니면 아니다.
     */
    public TakeoverVerdict askedToTakeOver(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        return requests.askedBy(origin.treeRootId(), caller.user().id(), origin.conversationId()).or(() -> delegatedBy(origin))
            .map(asked -> takesOver(caller, origin.conversationId(), origin.subtaskId(), asked.createdAt())).orElse(TakeoverVerdict.NO);
    }


    /** 그 실행이 하는 일을 맡긴 글이다. 사용자가 카드에서 그만둔 일이면 맡길 때 한 말도 거둔 것이라 비어 있다. */
    private Optional<ChatMessage> delegatedBy(AgentExecution origin) {
        return origin.subtaskId() == null || questions.stopped(origin.treeRootId()) ? Optional.empty()
            : delegated.messageOf(origin.userId(), origin.subtaskId()).flatMap(message -> requests.sent(message, origin.userId(), origin.conversationId()));
    }


    /**
     * 그 시각부터 사용자가 대화에 직접 쓴 글과 그 하위 작업의 질문 카드에 한 답을 함께 판단 모델에 묻는다. 단추가 대신 넣은 글은 사용자의 말이 아니라 넣지 않는다. 다른 구매나 스킬을 맡긴 글은 그
     * 일에 한 말이라 넣지 않는다. 구매 카드에서 오른 금액을 거절했으면 그 앞의 말도 거둔 것이라 거절한 뒤의 말만 본다.
     *
     * @param subtaskId 답을 볼 하위 작업. 하위 작업이 아니면 null 이다
     */
    private TakeoverVerdict takesOver(McpCaller caller, Long conversationId, Long subtaskId, Instant since) {
        Long userId = caller.user().id();
        Long request = requests.askedBy(caller.originExecution().treeRootId(), userId, conversationId).map(ChatMessage::id).orElse(null);
        Instant from = declinedAt(userId, conversationId, subtaskId, request).filter(since::isBefore).orElse(since);
        List<ChatMessage> said = saidHere(userId, conversationId, subtaskId, request, typed.since(userId, conversationId, from));
        Stream<TakeoverWords> written = said.subList(Math.max(0, said.size() - WRITTEN_LIMIT), said.size()).stream()
            .map(message -> TakeoverWords.written(message.createdAt(), String.join(PendingMessages.SEPARATOR, message.typed())));
        Stream<TakeoverWords> answered = subtaskId == null ? Stream.empty()
            : asks.answeredSince(userId, subtaskId, from).stream().flatMap(ask -> TakeoverWords.answered(ask.answeredAt(), ask.card()));
        return takeovers.takesOver(caller, Stream.concat(written, answered).toList());
    }


    /** 그 일의 구매 카드에서 오른 금액을 마지막으로 거절한 때다. 하위 작업이 아닌 실행이면 처음 부탁한 글로 맡긴 구매를 모두 본다. */
    private Optional<Instant> declinedAt(Long userId, Long conversationId, @Nullable Long subtaskId, @Nullable Long request) {
        List<Long> works = subtaskId != null ? List.of(subtaskId) : request == null ? List.of() : delegated.startedBy(userId, conversationId, request);
        return works.stream().flatMap(work -> choices.priceDeclinedAt(work).stream()).max(Comparator.naturalOrder());
    }


    /**
     * 다른 구매나 스킬을 맡긴 글을 뺀다. 지금 하는 일을 처음 부탁한 글은 그 글로 구매를 맡겼어도 남긴다. 한 글로 맡긴 구매 단계가 여럿이면 그 글은 단계마다의 부탁이다.
     *
     * @param request 지금 실행이 하는 일을 처음 부탁한 글. 카드를 마치고 이어 간 실행이면 그 실행을 연 글이 아니라 거슬러 찾은 글이다
     */
    private List<ChatMessage> saidHere(Long userId, Long conversationId, @Nullable Long subtaskId, @Nullable Long request, List<ChatMessage> said) {
        Set<Long> others = delegated.startingOtherWork(userId, conversationId, subtaskId, said.stream().map(ChatMessage::id).toList());
        return said.stream().filter(message -> message.id().equals(request) || !others.contains(message.id())).toList();
    }


    @Override
    public boolean leftBy(Long subtaskId) {
        synchronized (screens) {
            return subtasks.containsKey(subtaskId);
        }
    }


    @Override
    public void restarted(Collection<Long> subtaskIds) {
        synchronized (screens) {
            subtasks.keySet().removeAll(subtaskIds);
        }
    }


    /** 화면을 읽었다. 다른 주소로 옮겨 갔으면 지우고, 같은 대화의 새 질문으로 연 차례가 읽었으면 막힌 화면으로 보지 않는다. */
    public void read(McpCaller caller, ScreenRead screen) {
        Tab tab = tab(caller, screen.tabId());
        Blocked blocked;
        synchronized (screens) {
            blocked = screens.get(tab);
        }
        if (blocked == null) {
            return;
        }
        boolean moved = !blocked.page().equals(page(screen));
        if (moved || ask(caller).renews(blocked.ask())) {
            synchronized (screens) {
                screens.computeIfPresent(tab, (key, now) -> !now.equals(blocked) ? now : moved ? null : now.release());
            }
        }
    }


    /** 이 탭의 화면이나 이 호출이 맡은 일에 막은 기록이 남아 있는가. */
    boolean remembers(McpCaller caller, String tabId) {
        synchronized (screens) {
            return screens.containsKey(tab(caller, tabId)) || subtasks.containsKey(caller.originExecution().subtaskId());
        }
    }


    /** 그 탭에서 조작이 성공했다. 구매 단추를 누른 것은 아니라 맡은 일의 기록은 남긴다. */
    public void forget(McpCaller caller, String tabId) {
        synchronized (screens) {
            screens.computeIfPresent(tab(caller, tabId), (tab, blocked) -> blocked.release());
        }
    }


    /** 승인한 구매를 이어 가거나 구매 단추를 눌러도 된다고 확인했다. 맡은 일의 기록도 지운다. */
    public void allow(McpCaller caller, String tabId) {
        synchronized (screens) {
            screens.remove(tab(caller, tabId));
            subtasks.remove(caller.originExecution().subtaskId());
        }
    }


    /** 넘기기와 로그인, 간편인증 카드가 열리고 닫힐 때, 브라우저를 끌 때 온다. 어느 카드든 사람이 다녀온 화면은 새 화면으로 본다. */
    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        synchronized (screens) {
            screens.keySet().removeIf(tab -> event.userId().equals(tab.userId()));
            subtasks.values().removeIf(event.userId()::equals);
        }
    }


    private Ask ask(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        return new Ask(origin.conversationId(), questions.messageIdOf(origin.treeRootId()).orElse(null));
    }


    private static Tab tab(McpCaller caller, String tabId) {
        return new Tab(caller.user().id(), tabId);
    }


    private static String page(ScreenRead screen) {
        return Sha256.hex(Objects.toString(screen.documentUrl(), ""));
    }
}
