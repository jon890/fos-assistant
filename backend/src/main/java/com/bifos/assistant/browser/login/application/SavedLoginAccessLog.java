package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 저장한 로그인 값을 풀기 직전의 접근 사건과 그 결과를 줄의 사용 기록({@code history.accesses})에 남긴다(docs/features/connectors/chat-service-connection/design.md
 * 의 「PR2 저장한 로그인 꺼내기 기록」).
 *
 * <p>사건은 부르는 쪽 트랜잭션과 따로 새 트랜잭션에서 먼저 커밋한다. 부르는 쪽이 되돌아가도 접근은 남고, 남기지 못하면 부르는 쪽이 값을 풀지 않는다.
 * 공통 작업 기록이 배포되면 그 쓰기 계약으로 옮긴다. 값과 암호문은 받지 않는다.
 */
@Slf4j
@Component
public class SavedLoginAccessLog {

    /** 버전 경합에서 다시 해 볼 횟수다. */
    private static final int TRIES = 2;
    private final BrowserSavedLoginRepository repository;
    private final Clock clock;
    private final TransactionTemplate fresh;


    public SavedLoginAccessLog(BrowserSavedLoginRepository repository, Clock clock, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.clock = clock;
        this.fresh = new TransactionTemplate(transactionManager);
        this.fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }


    /**
     * 풀기 직전의 접근을 커밋한다.
     *
     * @param purpose {@code relogin} 이나 {@code owner_view}
     * @param fields 풀려는 칸
     * @param executionId 부른 실행 번호. 없으면 null
     * @return 접근 식별자. 줄이 없거나 커밋하지 못하면 빈 값이고 부르는 쪽은 풀지 않는다
     */
    public Optional<String> begin(Long rowId, String purpose, List<String> fields, Long executionId) {
        String id = UUID.randomUUID().toString();
        Instant now = clock.instant();
        SavedLoginHistory.Access access = new SavedLoginHistory.Access(id, now, purpose, fields, executionId, null, null);
        try {
            boolean written = retrying(() -> Boolean.TRUE.equals(fresh.execute(status -> repository.findById(rowId)
                .map(row -> {
                    row.replaceHistory(row.readHistory().access(access));
                    repository.saveAndFlush(row);
                    return true;
                })
                .orElse(false))));
            return written ? Optional.of(id) : Optional.empty();
        } catch (RuntimeException ex) {
            log.warn("저장한 로그인 접근을 기록하지 못해 값을 풀지 않는다 rowId={} kind={}", rowId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 그 접근에 결과를 붙인다. 접근은 이미 남았으므로 실패하면 경고만 남긴다. */
    public void settle(Long rowId, String accessId, boolean opened) {
        Instant now = clock.instant();
        try {
            retrying(() -> fresh.execute(status -> {
                repository.findById(rowId).ifPresent(row -> {
                    row.replaceHistory(row.readHistory().settle(accessId, opened ? "ok" : "failed", now));
                    repository.saveAndFlush(row);
                });
                return null;
            }));
        } catch (RuntimeException ex) {
            log.warn("저장한 로그인 접근의 결과를 기록하지 못했다 rowId={} kind={}", rowId, ex.getClass().getSimpleName());
        }
    }


    private static <T> T retrying(Supplier<T> work) {
        for (int attempt = 1;; attempt++) {
            try {
                return work.get();
            } catch (OptimisticLockingFailureException | DataIntegrityViolationException e) {
                if (attempt >= TRIES) {
                    throw e;
                }
            }
        }
    }
}
