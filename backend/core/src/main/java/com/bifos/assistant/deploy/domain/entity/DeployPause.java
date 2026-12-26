package com.bifos.assistant.deploy.domain.entity;

import com.bifos.assistant.deploy.domain.type.PauseCloseReason;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 배포 중 새 실행을 받지 않은 한 번이다(ADR-20261203 / deploy-intake). 상태의 뜻은 {@code docs/features/platform/zero-downtime-deploy/design.md} 의 「상태와 데이터」 가 갖는다.
 *
 * <p>시각은 모두 업무 시각이라 auditing 을 쓰지 않고 {@code DeployIntake} 가 주입된 시계로 적는다.
 */
@Entity
@Table(name = "deploy_pause")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DeployPause {

    /** 열린 줄의 {@code open_slot} 값이다. 고유 색인이 열린 줄을 하나로 지킨다. */
    public static final String OPEN = "OPEN";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "forced", nullable = false, updatable = false)
    private boolean forced;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "drained_at")
    private Instant drainedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason", length = 16)
    private PauseCloseReason closeReason;

    @Column(name = "open_slot", length = 8)
    private String openSlot;


    private DeployPause(boolean forced, Instant now) {
        this.forced = forced;
        this.startedAt = now.truncatedTo(ChronoUnit.MICROS);
        this.drainedAt = forced ? this.startedAt : null;
        this.openSlot = OPEN;
    }


    /** 받지 않기를 켠다. 강제 표시면 켠 순간 끊길 일이 없다고 답한 상태다. */
    public static DeployPause open(boolean forced, Instant now) {
        return new DeployPause(forced, now);
    }


    public boolean isOpen() {
        return closedAt == null;
    }


    public boolean isDrained() {
        return drainedAt != null;
    }
}
