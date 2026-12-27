package com.bifos.assistant.mcp.browser.application.service;

import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 구매 단추를 확인하지 못해 막은 화면을 탭마다 하나 기억한다. 사람이 대신 누르면 모르는 사이 결제할 수 있어, 비서가 진행할 수 없다며 그 화면을 넘기지 못하게 한다.
 *
 * <p>막은 그대로인 것이 확실할 때만 막힌 화면으로 본다. 그 뒤 조작이 하나라도 성공했거나, 화면이 옮겨 갔거나, 사람이 브라우저를 받아 갔거나, 사용자가 새로 부탁했으면 아니다.
 * 막은 담당과 그 결과를 받아 답하는 비서는 실행의 뿌리가 달라, 뿌리를 연 질문으로 같은 부탁인지 본다. 결과를 전하는 차례는 질문 없이 열리므로 같은 부탁으로 본다. 서버가 다시
 * 뜨면 비운다.
 */
@Component
@RequiredArgsConstructor
public class BlockedPurchaseScreens {
    /** 기억하는 화면 수다. 넘으면 오래된 것부터 비운다. */
    private static final int LIMIT = 1024;
    private final AgentExecutionRepository executions;
    private final Map<Tab, Blocked> screens = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Tab, Blocked> eldest) {
            return size() > LIMIT;
        }
    };


    private record Tab(Long userId, String id) {
    }

    /** @param page 주소의 해시. 원문은 남기지 않는다 */
    private record Blocked(String page, Ask ask) {
    }

    /** @param question 실행의 뿌리를 연 사용자 글. 맡긴 일의 결과를 전하는 차례처럼 질문 없이 열렸으면 null 이다 */
    private record Ask(Long conversationId, Long question) {
        /** 막은 부탁 {@code before} 를 그대로 이어 가는가. 그 사이 사용자가 다른 말을 했어도 새 질문으로 연 차례가 아니면 이어 가는 것이다. */
        private boolean continues(Ask before) {
            return Objects.equals(conversationId, before.conversationId()) && (question == null || question.equals(before.question()));
        }
    }


    public void block(McpCaller caller, ScreenRead screen) {
        Blocked blocked = new Blocked(page(screen), ask(caller));
        synchronized (screens) {
            screens.put(tab(caller, screen.tabId()), blocked);
        }
    }


    /** 같은 부탁에서 막은 화면 그대로인가. */
    public boolean blocked(McpCaller caller, ScreenRead screen) {
        Blocked blocked;
        synchronized (screens) {
            blocked = screens.get(tab(caller, screen.tabId()));
        }
        return blocked != null && blocked.page().equals(page(screen)) && ask(caller).continues(blocked.ask());
    }


    /** 화면을 읽었다. 다른 주소로 옮겨 갔으면 지운다. */
    public void read(McpCaller caller, ScreenRead screen) {
        synchronized (screens) {
            screens.computeIfPresent(tab(caller, screen.tabId()), (tab, blocked) -> blocked.page().equals(page(screen)) ? blocked : null);
        }
    }


    boolean remembers(McpCaller caller, String tabId) {
        synchronized (screens) {
            return screens.containsKey(tab(caller, tabId));
        }
    }


    /** 승인한 구매를 이어 가거나, 그 탭에서 조작이 성공했거나 구매 단추를 눌러도 된다고 확인했다. */
    public void forget(McpCaller caller, String tabId) {
        synchronized (screens) {
            screens.remove(tab(caller, tabId));
        }
    }


    /** 넘기기와 로그인, 간편인증 카드가 열리고 닫힐 때, 브라우저를 끌 때 온다. 어느 카드든 사람이 다녀온 화면은 새 화면으로 본다. */
    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        synchronized (screens) {
            screens.keySet().removeIf(tab -> event.userId().equals(tab.userId()));
        }
    }


    private Ask ask(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        AgentExecution root = origin.rootExecutionId() == null ? origin : executions.findById(origin.rootExecutionId()).orElse(origin);
        return new Ask(origin.conversationId(), root.questionMessageId());
    }


    private static Tab tab(McpCaller caller, String tabId) {
        return new Tab(caller.user().id(), tabId);
    }


    private static String page(ScreenRead screen) {
        return Sha256.hex(Objects.toString(screen.documentUrl(), ""));
    }
}
