package com.bifos.assistant.user.application;

import com.bifos.assistant.user.domain.type.SiteNoticeKind;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.infra.repository.SiteNoticeRepository;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 사용자마다 사이트별로 한 번만 보이는 안내를 적는다(docs/features/browser/login-keep/design.md 「사이트마다 한 번의 기록」). 사이트는 등록 도메인이다.
 *
 * <p>대화와 답할 사람이 없는 실행이 같은 기록을 보므로 어느 쪽에서든 한 번 보이면 다른 쪽에도 다시 붙지 않는다. 두 답이 동시에 같은 사이트를 더하면 기본
 * 키가 한 줄만 남기고 한쪽만 더한 사이트로 받는다.
 *
 * <p>새로 적은 사이트는 커밋된 뒤 사이트마다 INFO 로그 한 줄로 남긴다. 운영에서 기록을 확인하는 줄이라 사이트와 종류만 담고 사용자를 알 수 있는 값은 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SiteNotices {

    private final SiteNoticeRepository notices;
    private final AppUserRepository users;


    /**
     * 로그인 상태 유지를 알린 사이트로 더한다. 부르는 쪽 트랜잭션 안에서 돈다.
     *
     * @return 이번에 처음 더한 사이트. 이미 있던 사이트와 사용자가 없을 때는 빠진다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> addKeep(Long userId, Collection<String> sites) {
        return add(userId, SiteNoticeKind.KEEP, sites);
    }


    /**
     * 약관 안내를 보인 사이트로 더한다. 부르는 쪽 트랜잭션 안에서 돈다. 한 트랜잭션에서는 {@link #addKeep} 뒤에 한 번만 부른다. 나눠 부르면 두 답이 줄을 넣는
     * 순서가 어긋나 교착될 수 있다.
     *
     * @return 이번에 처음 더한 사이트. 이미 있던 사이트와 사용자가 없을 때는 빠진다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> addTerms(Long userId, Collection<String> sites) {
        return add(userId, SiteNoticeKind.TERMS, sites);
    }


    private List<String> add(Long userId, SiteNoticeKind kind, Collection<String> sites) {
        Set<String> missing = new LinkedHashSet<>(sites);
        if (!missing.isEmpty()) {
            missing.removeAll(notices.findShown(userId, kind, missing));
        }
        if (missing.isEmpty() || !users.existsById(userId)) {
            return List.of();
        }
        Set<String> added = new HashSet<>();
        // 두 답이 여러 사이트를 서로 다른 순서로 넣다 맞물려 기다리지 않게 늘 같은 순서로 넣는다
        missing.stream().sorted().filter(site -> notices.addIfAbsent(userId, kind, site) > 0).forEach(added::add);
        List<String> inGivenOrder = missing.stream().filter(added::contains).toList();
        if (!inGivenOrder.isEmpty()) {
            logAfterCommit(kind, inGivenOrder);
        }
        return inGivenOrder;
    }


    /** 답 저장이 실패하면 기록도 함께 되돌아가므로 커밋된 뒤에만 남긴다. */
    private static void logAfterCommit(SiteNoticeKind kind, List<String> sites) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sites.forEach(site -> log.info("사이트 안내를 기록했다 site={} kind={}", site, kind.name().toLowerCase(Locale.ROOT)));
            }
        });
    }
}
