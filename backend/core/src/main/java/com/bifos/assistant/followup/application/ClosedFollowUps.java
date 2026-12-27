package com.bifos.assistant.followup.application;

import com.bifos.assistant.followup.application.dto.ClosedFollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사용자가 그 범위에 끝내거나 그만둔 할 일을 읽는다. 완료한 일이 부른다. 쓰지 않는다. */
@Service
@RequiredArgsConstructor
public class ClosedFollowUps {
    private static final Set<FollowUpStatus> CLOSED = Set.of(FollowUpStatus.DONE, FollowUpStatus.DROPPED);

    private final FollowUpRepository followUps;


    /** 닫은 시각이 {@code [from, to)} 인 줄이다. 대화와 계기를 가리지 않는다. 닫은 시각 내림차순이다. */
    @Transactional(readOnly = true)
    public List<ClosedFollowUp> between(Long userId, Instant from, Instant to) {
        return followUps.findByUserIdAndStatusInAndClosedAtGreaterThanEqualAndClosedAtLessThan(userId, CLOSED, from, to).stream()
            .map(row -> new ClosedFollowUp(row.publicId(), row.conversationId(), row.proposedByExecutionId(), row.title(), row.dueAt(),
                row.status(), row.closedAt()))
            .sorted(Comparator.comparing(ClosedFollowUp::closedAt).reversed())
            .toList();
    }


    /** 그 사용자가 할 일을 처음 만든 시각이다. 할 일이 없으면 비어 있다. 상태를 가리지 않는다. */
    @Transactional(readOnly = true)
    public Optional<Instant> firstCreatedAt(Long userId) {
        return Optional.ofNullable(followUps.findFirstCreatedAt(userId));
    }
}
