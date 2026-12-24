package com.bifos.assistant.mcp.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.orchestration.application.dto.WorkCreated;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionContextSource;
import com.bifos.assistant.usage.execution.infra.ExecutionContextSourceRepository;
import com.bifos.assistant.user.application.PurchaseReach;
import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결제가 확인되지 않은 사이트를 미리 알리는 {@code purchase_reach} 항목이다(docs/features/connectors/purchase-site-reach/design.md 「안내할 사실」).
 * 맡기기 도구와 후보 도구가 결과에 넣고, 문장은 비서가 쓴다.
 *
 * <p>대화마다 사이트당 한 번만 준다. 사용자 줄을 잠근 짧은 트랜잭션에서 사이트를 정하고 {@code PURCHASE_REACH_NOTICE} 출처 줄을 남겨, 메인 실행과 하위 작업이
 * 함께 정해도 한쪽만 받는다. 정하지 못해도 맡기기와 후보 카드는 그대로 진행한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PurchaseReachNotices {

    public static final String KEY = "purchase_reach";
    static final String SOURCE = "PURCHASE_REACH_NOTICE";
    private static final int ATTEMPTS = 2;
    private static final String INSTRUCTION;

    static {
        try (InputStream in = new ClassPathResource("mcp/purchase-reach.json").getInputStream()) {
            INSTRUCTION = JsonMapper.builder().build().readTree(in).required("instruction").asString();
        } catch (IOException ex) {
            throw new IllegalStateException("구매 사이트 안내 지시 글을 읽지 못했습니다", ex);
        }
    }

    private final AppUserRepository users;
    private final PurchaseReach reach;
    private final ExecutionContextSourceRepository sources;
    private final PlatformTransactionManager transactions;


    /**
     * 이번에 알리기로 정한 사이트들이다.
     *
     * @param sites 출처 줄을 남긴 등록 도메인
     * @param body 도구 결과에 넣을 값. 알릴 것이 없으면 비어 있다
     */
    public record Notice(Long executionId, List<String> sites, Map<String, Object> body) {

        static final Notice NONE = new Notice(null, List.of(), Map.of());


        /** 도구 결과에 항목을 넣는다. 알릴 것이 없으면 그대로 둔다. */
        public void putInto(Map<String, Object> result) {
            if (!sites.isEmpty()) {
                result.put(KEY, body);
            }
        }
    }


    /**
     * 알릴 사이트를 정하고 출처 줄을 남긴다. 이미 이 대화에서 알렸거나 실제 결제가 확인된 사이트는 뺀다.
     *
     * @param written 도메인이나 주소. 등록 도메인으로 읽을 수 없는 값은 버린다
     */
    public Notice claim(AgentExecution caller, Collection<String> written) {
        Set<String> sites = new LinkedHashSet<>();
        written.forEach(value -> siteOf(value).ifPresent(sites::add));
        if (sites.isEmpty() || caller.conversationId() == null) {
            return Notice.NONE;
        }
        try {
            for (int attempt = 1;; attempt++) {
                try {
                    return fresh().execute(status -> decide(caller, sites));
                } catch (DataIntegrityViolationException ex) {
                    // 같은 실행의 다른 도구 호출이 같은 순서의 출처 줄을 먼저 남겼다. 순서를 다시 읽어 한 번만 더 한다
                    if (attempt >= ATTEMPTS) {
                        throw ex;
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.warn("purchase reach notice skipped executionId={} kind={}", caller.id(), ex.getClass().getSimpleName());
            return Notice.NONE;
        }
    }


    /** 맡기기를 저장한다. 거절되거나 저장에 실패하면 다시 맡길 때 알리도록 이번에 남긴 줄을 지운다. */
    public WorkCreated keepIfAccepted(Notice notice, Supplier<WorkCreated> creation) {
        boolean kept = false;
        try {
            WorkCreated created = creation.get();
            kept = created.accepted();
            return created;
        } finally {
            if (!kept) {
                release(notice);
            }
        }
    }


    private void release(Notice notice) {
        if (notice.sites().isEmpty()) {
            return;
        }
        try {
            fresh().executeWithoutResult(status -> sources.deleteRefs(notice.executionId(), SOURCE, notice.sites()));
        } catch (RuntimeException ex) {
            log.warn("purchase reach notice not released executionId={} kind={}", notice.executionId(), ex.getClass().getSimpleName());
        }
    }


    private Notice decide(AgentExecution caller, Set<String> sites) {
        users.findByIdForUpdate(caller.userId()).orElseThrow();
        Set<String> open = new LinkedHashSet<>(sites);
        sources.refsInConversation(caller.conversationId(), SOURCE).forEach(open::remove);
        if (open.isEmpty()) {
            return Notice.NONE;
        }
        Map<String, PurchaseStage> farthest = reach.farthest(caller.userId());
        open.removeIf(site -> farthest.get(site) == PurchaseStage.PAID);
        if (open.isEmpty()) {
            return Notice.NONE;
        }
        Integer last = sources.lastPosition(caller.id());
        int position = last == null ? 0 : last + 1;
        List<ExecutionContextSource> rows = new ArrayList<>();
        List<Map<String, Object>> items = new ArrayList<>();
        for (String site : open) {
            rows.add(ExecutionContextSource.of(caller.id(), position++, SOURCE, site, "NONE", "UNKNOWN"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("site", site);
            if (farthest.get(site) != null) {
                item.put("reached", label(farthest.get(site)));
            }
            items.add(item);
        }
        sources.saveAllAndFlush(rows);
        return new Notice(caller.id(), List.copyOf(open), Map.of("sites", items, "instruction", INSTRUCTION));
    }


    private static String label(PurchaseStage stage) {
        return switch (stage) {
            case LOGIN -> "로그인";
            case ITEM -> "상품 선택";
            case ORDER_SHEET -> "주문서";
            case PAY_CARD -> "결제 직전";
            case PAID -> "실제 결제";
        };
    }


    private static Optional<String> siteOf(String written) {
        return LoginSites.urlSite(written).or(() -> LoginSites.site(written));
    }


    private TransactionTemplate fresh() {
        var template = new TransactionTemplate(transactions);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }
}
