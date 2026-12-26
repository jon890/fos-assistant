package com.bifos.assistant.quality.checkmodel.application;

import com.bifos.assistant.chat.modelchoice.application.dto.PinnedRunFailed;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration.FailureKind;
import com.bifos.assistant.quality.domain.type.CheckReason;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 모델을 고정한 실행이 provider 때문에 실패한 까닭을 실행 번호마다 기억한다. 최근 {@value #LIMIT} 개만 둔다.
 *
 * <p>실행 줄의 오류 코드로는 구독 서비스가 알린 한도와 토큰 거절을 구분하지 못한다. 메모리에만 둔다. 재기동하면 도는 확인은 {@code INTERRUPTED} 로 끝나므로 잃어도
 * 된다.
 */
@Component
public class PinnedRunFailures {

    static final int LIMIT = 500;

    private final Map<Long, FailureKind> kinds = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, FailureKind> eldest) {
            return size() > LIMIT;
        }
    });


    @EventListener
    public void remember(PinnedRunFailed event) {
        if (event.executionId() != null) {
            kinds.put(event.executionId(), event.kind());
        }
    }


    /** 그 실행들 가운데 provider 때문에 실패한 가장 나중 실행의 까닭이다. 목록에 없는 실행의 실패는 보지 않는다. */
    public Optional<CheckReason> reasonOf(Collection<Long> executionIds) {
        return executionIds.stream()
            .filter(Objects::nonNull)
            .sorted(Comparator.reverseOrder())
            .map(kinds::get)
            .filter(Objects::nonNull)
            .findFirst()
            .map(kind -> switch (kind) {
                case QUOTA -> CheckReason.MODEL_QUOTA_EXHAUSTED;
                case AUTH -> CheckReason.MODEL_CREDENTIAL_REJECTED;
                case BILLING, OVERLOAD, UNAVAILABLE, CONNECT_FAILED, MODEL_REJECTED -> CheckReason.MODEL_UNAVAILABLE;
            });
    }
}
