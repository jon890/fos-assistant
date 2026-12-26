package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.application.dto.ConnectionUsed;
import com.bifos.assistant.connector.connection.domain.BoundUse;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorCallSucceeded;
import com.bifos.assistant.orchestration.trace.application.dto.ToolCallSucceeded;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 비서가 연결의 도구를 마지막으로 성공해 쓴 시각을 적는다(docs/features/connectors/connector/flow.md 의 「마지막 사용 시각」).
 *
 * <p>대화, 예약 작업, 브리핑을 모두 센다(사용자 결정 2026-12-24). 실패한 호출은 사건이 오지 않는다. 연결 확인은 사용이 아니다.
 *
 * <p>호출마다 쓰지 않는다. 적어 둔 시각에서 {@link #INTERVAL} 이 지나야 다시 쓰고, 겹친 호출은 조건부 update 하나만 이긴다. 어느 연결인지
 * 하나로 정해지지 않으면 적지 않는다. 남의 연결이나 다른 연결에 적지 않는 것이 빠뜨리지 않는 것보다 중요하다.
 *
 * <p>연결 줄은 계정을 바꿔도 그대로다. 그래서 사건마다 어느 때의 연결로 불렀는지를 받아, 지금 계정이 그 뒤에 시작했으면 적지 않는다.
 */
@Service
@RequiredArgsConstructor
public class ConnectionUses {
    /** 화면은 분까지만 보이므로 그보다 잦은 쓰기는 하지 않는다. */
    static final Duration INTERVAL = Duration.ofMinutes(1);

    private final ConnectorBindingRepository bindings;
    private final ConnectorConnectionRepository connections;
    private final Clock clock;


    /** Hermes 안에서 부른 도구다. 도구의 등록 이름으로 그 profile 에 붙은 연결을 찾는다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onToolCall(ToolCallSucceeded event) {
        recordOnly(event.profileName(), event.startedAfter(), use -> use.owns(event.toolName()));
    }


    /** Control Plane 이 대시보드로 부른 도구다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onConnectorCall(ConnectorCallSucceeded event) {
        recordOnly(event.profile(), event.revision(), use -> use.connectorId().equals(event.connectorId()));
    }


    /** 부른 쪽이 연결 번호를 안다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onConnectionUsed(ConnectionUsed event) {
        write(event.connectionId(), clock.instant(), event.revision());
    }


    private void recordOnly(String profile, Instant asOf, Predicate<BoundUse> matches) {
        List<BoundUse> found = bindings.findUsesByProfile(profile).stream().filter(matches).toList();
        if (found.size() != 1) {
            return;
        }
        BoundUse use = found.getFirst();
        Instant now = clock.instant();
        // 잦은 호출은 읽기로 끝낸다. 겹친 호출은 아래 update 의 조건이 막는다.
        if (use.lastUsedAt() == null || !use.lastUsedAt().isAfter(now.minus(INTERVAL))) {
            write(use.connectionId(), now, asOf);
        }
    }


    private void write(Long connectionId, Instant now, Instant asOf) {
        connections.recordUse(connectionId, now, now.minus(INTERVAL), asOf);
    }
}
