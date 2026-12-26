package com.bifos.assistant.proactive.seed.domain.entity;

import com.bifos.assistant.proactive.seed.domain.type.KnowledgeSeedState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 처음 채우기 대상 사용자 한 사람의 작업 상태다(ADR-20261203 / personal-knowledge). 줄은 배포 마이그레이션만 넣는다. 상태는
 * {@code KnowledgeSeedRepository} 의 조건부 갱신으로만 바꿔, 두 차례가 같은 줄을 함께 고치지 않게 한다.
 */
@Entity
@Table(name = "knowledge_seed")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class KnowledgeSeed {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private KnowledgeSeedState state;

    /** 실패하거나 멈춘 시도 수. */
    @Column(name = "attempts", nullable = false)
    private int attempts;

    /** 마지막으로 연 살펴보기 줄. 열기 전이면 비어 있다. */
    @Column(name = "proactive_check_id")
    private Long proactiveCheckId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
