package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.dto.SiteTerms;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 약관으로 AI 접속을 금지한 사이트를 연 브라우저 도구 결과에 넣는 {@code site_terms} 항목이다(docs/features/browser/login-keep/design.md 「약관 안내」).
 * 사실은 공용 playbook 의 {@code terms} 절이 갖고 사이트 목록을 코드에 두지 않는다.
 *
 * <p>사람이 연 대화에서는 안내 문장과 "첫 답 끝에 한 번 붙이고 계속하겠다는 답은 기억에 남긴다" 는 지시를 준다. 그 대화에 사람이 연 turn 의 비서 답이 이미 그
 * 문장을 담았으면 넣지 않는다. 예약 작업처럼 사람이 없는 실행의 답은 Control Plane 이 붙인 안내라 사용자가 답한 것이 아니므로 세지 않는다. 사람이 없는
 * 실행에는 문장 없이 "결과에 쓰지 않는다" 는 지시만 준다. 안내는 Control Plane 이 답 끝에 붙인다. 한 실행에서 같은 사이트는 한 번만 넣는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserSiteTerms {

    /** 이 대화에서 이미 안내했는지 볼 최근 비서 답의 수다. */
    static final int RECENT_ANSWERS = 100;
    static final int MAX_ENTRIES = 1000;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 대화에 주는 지시 글이다. 원문은 {@code mcp/site-terms.json} 이 갖는다. */
    private static final String ATTENDED;
    /** 사람이 없는 실행에 주는 지시 글이다. */
    private static final String UNATTENDED;

    static {
        try (InputStream in = new ClassPathResource("mcp/site-terms.json").getInputStream()) {
            JsonNode texts = JSON.readTree(in);
            ATTENDED = texts.required("attended").asString();
            UNATTENDED = texts.required("unattended").asString();
        } catch (IOException ex) {
            throw new IllegalStateException("약관 안내 지시 글을 읽지 못했습니다", ex);
        }
    }

    private final ServicePlaybooks playbooks;
    private final SessionOwnerResolver owners;
    private final AnswerTexts answers;
    private final AgentExecutionRepository executions;
    private final PurchaseRequests purchases;
    private final Set<String> given = new LinkedHashSet<>();


    /** 그 호스트를 연 도구 결과에 넣을 항목이다. 넣을 것이 없거나 정하지 못하면 빈 값이고 도구 결과는 그대로 둔다. */
    public Optional<Map<String, Object>> forHost(McpCaller caller, String host) {
        try {
            return decide(caller, host);
        } catch (RuntimeException ex) {
            log.warn("browser site terms skipped executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    private Optional<Map<String, Object>> decide(McpCaller caller, String host) {
        if (host == null || host.isBlank()) {
            return Optional.empty();
        }
        Optional<SiteTerms> found = playbooks.termsForHost(host, purchases.usesChoice(caller.originExecution()));
        if (found.isEmpty() || !firstInExecution(caller.executionId(), found.get().site())) {
            return Optional.empty();
        }
        SiteTerms terms = found.get();
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("site", terms.site());
        if (owners.unattendedTree(caller.originExecution())) {
            item.put("instruction", UNATTENDED);
            return Optional.of(item);
        }
        Long conversationId = caller.originExecution().conversationId();
        if (conversationId != null && shownToPerson(conversationId, terms.notice())) {
            return Optional.empty();
        }
        item.put("notice", terms.notice());
        item.put("instruction", ATTENDED);
        return Optional.of(item);
    }


    /** 그 대화에서 사람이 연 turn 의 답이 그 문장을 담았는가. 사람이 없는 실행의 답만 담았으면 아니다. */
    private boolean shownToPerson(Long conversationId, String notice) {
        List<Long> runs = answers.recentAnswerExecutionsContaining(conversationId, notice, RECENT_ANSWERS);
        if (runs.isEmpty()) {
            return false;
        }
        if (runs.stream().anyMatch(Objects::isNull)) {
            return true;
        }
        List<Long> distinct = runs.stream().distinct().toList();
        return executions.countUnattendedIn(distinct) < distinct.size();
    }


    private boolean firstInExecution(Long executionId, String site) {
        String key = executionId + "\n" + site;
        synchronized (given) {
            if (!given.add(key)) {
                return false;
            }
            if (given.size() > MAX_ENTRIES) {
                given.remove(given.iterator().next());
            }
            return true;
        }
    }
}
