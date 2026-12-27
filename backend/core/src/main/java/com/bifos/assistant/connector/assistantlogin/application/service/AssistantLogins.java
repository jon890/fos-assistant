package com.bifos.assistant.connector.assistantlogin.application.service;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.SavedLoginHint;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 로그인에서 멈춘 일을 카드로 사람에게 넘기기 전에 비서가 저장한 로그인으로 해 볼 수 있는지 정한다(docs/features/browser/assistant-login/design.md 의 "다른
 * 입구"). 서버는 저장한 값을 스스로 넣지 않고, 쓸 수 있다고 비서에게 알리기만 한다. 같은 답을 되풀이하지 않게 알린 것을 메모리에 둔다. 서버가 다시 뜨면 한 번 더
 * 알릴 수 있다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantLogins {

    private static final int MAX_TOLD = 512;

    private final LoginWorks works;
    private final SavedLogins saved;
    private final BrowserTabControl tabs;
    private final AgentExecutionRepository executions;
    /** 일과 사이트마다 알린 때의 남은 시도 횟수다. */
    private final Map<String, Integer> told = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
            return size() > MAX_TOLD;
        }
    });


    /** 이 일이 그 사이트의 저장한 로그인을 아직 써 보지 않았고, 쓸 수 있다고 알린 적도 없는가. 참이면 알린 것으로 적는다. 던지지 않는다. */
    public boolean untried(AgentExecution origin, String site) {
        return offer(origin, site, false);
    }


    /**
     * 플러그인이 그 탭의 로그인 화면에서 멈춘 일을 비서가 저장한 로그인으로 이어 갈 수 있는가. 비서가 지금 보는 화면이 그 탭일 때만이다. 앞서 알린 뒤 값을 넣어 보지
     * 않고 다시 멈췄으면 거짓이라 카드가 뜬다. 던지지 않는다.
     */
    public boolean stopped(BrowserKey browserKey, Long originExecutionId, String tab) {
        try {
            return tabs.current(browserKey).filter(page -> page.id().equals(tab)).flatMap(page -> LoginSites.urlSite(page.url()))
                .filter(site -> executions.findById(originExecutionId).filter(origin -> offer(origin, site, true)).isPresent()).isPresent();
        } catch (RuntimeException ex) {
            log.warn("assistant login check failed executionId={} kind={}", originExecutionId, ex.getClass().getSimpleName());
            return false;
        }
    }


    private boolean offer(AgentExecution origin, String site, boolean tried) {
        try {
            Optional<String> work = works.of(origin);
            if (work.isEmpty()) {
                return false;
            }
            int left = saved.hint(origin.userId(), site, work.get()).map(AssistantLogins::tries).orElse(0);
            if (left <= 0 || !tried && left < SavedLoginHistory.WORK_ATTEMPTS) {
                return false;
            }
            Integer before = told.put(work.get() + ":" + LoginSites.key(site), left);
            return before == null || tried && before != left;
        } catch (RuntimeException ex) {
            log.warn("assistant login check failed executionId={} kind={}", origin.id(), ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 더 해 볼 수 있는 횟수다. 기억한 간편 로그인은 비밀번호를 쓰지 않아 넣은 횟수로 세지 않는다. */
    private static int tries(SavedLoginHint hint) {
        if (hint.method() != null) {
            return SavedLoginHistory.WORK_ATTEMPTS;
        }
        return hint.status().usable() ? hint.attemptsLeft() : 0;
    }
}
