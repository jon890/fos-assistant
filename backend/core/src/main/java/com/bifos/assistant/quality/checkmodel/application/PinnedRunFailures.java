package com.bifos.assistant.quality.checkmodel.application;

import com.bifos.assistant.chat.modelchoice.application.dto.PinnedRunFailed;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration.FailureKind;
import com.bifos.assistant.quality.domain.type.CheckReason;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 모델을 고정한 실행이 provider 때문에 실패한 마지막 까닭을 에이전트와 provider 마다 하나씩 기억한다.
 *
 * <p>실행 줄의 오류 코드로는 구독 서비스가 알린 한도와 토큰 거절을 구분하지 못한다. 메모리에만 둔다. 재기동하면 도는 확인은 {@code INTERRUPTED} 로 끝나므로 잃어도
 * 된다.
 */
@Component
@RequiredArgsConstructor
public class PinnedRunFailures {

    private final Map<Key, Failure> latest = new ConcurrentHashMap<>();
    private final Clock clock;


    private record Key(Long agentId, String provider) {
    }

    private record Failure(FailureKind kind, Instant at) {
    }


    @EventListener
    public void remember(PinnedRunFailed event) {
        if (event.agentId() != null && event.provider() != null) {
            latest.put(new Key(event.agentId(), event.provider()), new Failure(event.kind(), clock.instant()));
        }
    }


    /** 그 에이전트들이 {@code since} 뒤에 그 provider 로 돌다 실패한 마지막 까닭이다. */
    public Optional<CheckReason> reasonSince(Collection<Long> agentIds, String provider, Instant since) {
        return agentIds.stream()
            .filter(Objects::nonNull)
            .map(agentId -> latest.get(new Key(agentId, provider)))
            .filter(failure -> failure != null && !failure.at().isBefore(since))
            .max(Comparator.comparing(Failure::at))
            .map(failure -> switch (failure.kind()) {
                case QUOTA -> CheckReason.MODEL_QUOTA_EXHAUSTED;
                case AUTH -> CheckReason.MODEL_CREDENTIAL_REJECTED;
                case BILLING, OVERLOAD, UNAVAILABLE, CONNECT_FAILED -> CheckReason.MODEL_UNAVAILABLE;
            });
    }
}
