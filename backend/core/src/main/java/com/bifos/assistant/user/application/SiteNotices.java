package com.bifos.assistant.user.application;

import com.bifos.assistant.user.infra.SiteNoticeRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 사용자마다 사이트별로 한 번만 보이는 안내를 적는다(docs/features/browser/login-keep/design.md 「사이트마다 한 번의 기록」). 칸은
 * {@code app_user.site_notices} 의 {@code {"keep":[...],"terms":[...]}} 이고 값은 등록 도메인이다.
 *
 * <p>대화와 답할 사람이 없는 실행이 같은 칸을 보므로 어느 쪽에서든 한 번 보이면 다른 쪽에도 다시 붙지 않는다. 사용자 줄을 잠근 뒤 없는 사이트만 더해,
 * 두 답이 동시에 같은 사이트를 더하려 해도 한쪽만 더한 사이트로 받는다. 한 칸을 더할 때 다른 칸과 모르는 칸은 그대로 둔다.
 *
 * <p>새로 적은 사이트는 커밋된 뒤 사이트마다 INFO 로그 한 줄로 남긴다. 운영에서 기록을 확인하는 줄이라 사이트와 종류만 담고 사용자를 알 수 있는 값은 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SiteNotices {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String KEEP = "keep";
    private static final String TERMS = "terms";

    private final SiteNoticeRepository notices;


    /**
     * 로그인 상태 유지를 알린 사이트로 더한다. 부르는 쪽 트랜잭션 안에서 돈다.
     *
     * @return 이번에 처음 더한 사이트. 이미 있던 사이트, 사용자가 없을 때, 칸을 읽지 못할 때는 빠진다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> addKeep(Long userId, Collection<String> sites) {
        return add(userId, KEEP, sites);
    }


    /**
     * 약관 안내를 보인 사이트로 더한다. 부르는 쪽 트랜잭션 안에서 돈다.
     *
     * @return 이번에 처음 더한 사이트. 이미 있던 사이트, 사용자가 없을 때, 칸을 읽지 못할 때는 빠진다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> addTerms(Long userId, Collection<String> sites) {
        return add(userId, TERMS, sites);
    }


    private List<String> add(Long userId, String field, Collection<String> sites) {
        List<String> rows = notices.lockAndReadJson(userId);
        if (rows.isEmpty() || sites.isEmpty()) {
            return List.of();
        }
        ObjectNode root;
        try {
            JsonNode read = rows.getFirst() == null ? JSON.createObjectNode() : JSON.readTree(rows.getFirst());
            if (!(read instanceof ObjectNode object)) {
                log.warn("site notices is not an object userId={}", userId);
                return List.of();
            }
            root = object;
        } catch (JacksonException ex) {
            log.warn("site notices unreadable userId={}", userId);
            return List.of();
        }
        ArrayNode listed = root.get(field) instanceof ArrayNode array ? array : root.putArray(field);
        Set<String> had = new LinkedHashSet<>();
        listed.forEach(value -> had.add(value.asString("")));
        List<String> added = new ArrayList<>();
        for (String site : new LinkedHashSet<>(sites)) {
            if (had.add(site)) {
                listed.add(site);
                added.add(site);
            }
        }
        if (!added.isEmpty()) {
            notices.store(userId, JSON.writeValueAsString(root));
            logAfterCommit(field, List.copyOf(added));
        }
        return added;
    }


    /** 답 저장이 실패하면 기록도 함께 되돌아가므로 커밋된 뒤에만 남긴다. */
    private static void logAfterCommit(String field, List<String> sites) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sites.forEach(site -> log.info("사이트 안내를 기록했다 site={} kind={}", site, field));
            }
        });
    }
}
