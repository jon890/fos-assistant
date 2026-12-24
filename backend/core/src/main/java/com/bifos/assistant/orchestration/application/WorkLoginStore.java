package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.port.WorkLoginRecords;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.infra.WorkLoginRepository;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 자동 로그인의 진행을 그 일의 첫 줄에 적는다. 하위 작업이면 {@code delegated_subtask}, 그 밖의 실행이면 트리 루트의 {@code agent_execution} 이다. 엔티티로
 * 저장하면 도는 실행의 저장이 옛 값으로 덮을 수 있어 칸 하나만 쓰는 쿼리를 쓴다.
 */
@Component
@RequiredArgsConstructor
public class WorkLoginStore implements WorkLoginRecords {

    private final WorkLoginRepository rows;
    private final PlatformTransactionManager transactions;


    @Override
    public boolean change(BrowserKey browserKey, Function<String, Optional<String>> change) {
        // 부르는 쪽 트랜잭션이 되돌아가도 값을 넣은 기록은 남아야 한다
        TransactionTemplate own = new TransactionTemplate(transactions);
        own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return Boolean.TRUE.equals(own.execute(status -> {
            Optional<Long> subtask = BrowserTurnKeys.subtaskId(browserKey.work());
            if (subtask.isPresent()) {
                return found(Optional.of(rows.lockSubtask(subtask.get(), browserKey.userId()))).flatMap(change)
                    .map(json -> rows.writeSubtask(subtask.get(), json) == 1).orElse(false);
            }
            return BrowserTurnKeys.rootId(browserKey.work()).flatMap(id -> found(Optional.of(rows.lockExecution(id, browserKey.userId()))).flatMap(change)
                .map(json -> rows.writeExecution(id, json) == 1)).orElse(false);
        }));
    }


    private static Optional<String> found(Optional<List<String>> read) {
        return read.filter(values -> !values.isEmpty()).map(List::getFirst);
    }
}
