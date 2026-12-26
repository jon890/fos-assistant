package com.bifos.assistant.connector.filesend.application;

import com.bifos.assistant.connector.filesend.application.dto.FileSendTicket;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 확인 창 한 번에 보내기 한 번만 허락하는 표다. 단추를 두 번 누르거나 요청이 겹쳐도 한 번만 보낸다.
 *
 * <p>JVM 메모리에 둔다. Control Plane 이 한 대이고, 재시작으로 비워지면 사용자가 확인 창을 다시 연다.
 */
@Component
public class FileSendTickets {
    static final Duration LIFETIME = Duration.ofMinutes(5);

    private final Map<UUID, FileSendTicket> tickets = new ConcurrentHashMap<>();
    private final Clock clock;


    // 검사가 시각을 고정할 수 있게 Clock 을 받는 생성자를 따로 둔다.
    @Autowired
    public FileSendTickets() {
        this(Clock.systemUTC());
    }


    FileSendTickets(Clock clock) {
        this.clock = clock;
    }


    UUID issue(long userId, long connectionId, String connectorId, long fileId, String address) {
        Instant now = Instant.now(clock);
        tickets.values().removeIf(ticket -> !now.isBefore(ticket.expiresAt()));
        UUID id = UUID.randomUUID();
        tickets.put(id, new FileSendTicket(userId, connectionId, connectorId, fileId, address, now.plus(LIFETIME)));
        return id;
    }


    /** 표를 쓰고 없앤다. 없거나 만료했거나 남의 표면 빈 값이다. 남의 표는 없애지 않는다. */
    Optional<FileSendTicket> redeem(long userId, UUID id) {
        FileSendTicket ticket = tickets.get(id);
        if (ticket == null || ticket.userId() != userId || !tickets.remove(id, ticket)) {
            return Optional.empty();
        }
        return Instant.now(clock).isBefore(ticket.expiresAt()) ? Optional.of(ticket) : Optional.empty();
    }
}
