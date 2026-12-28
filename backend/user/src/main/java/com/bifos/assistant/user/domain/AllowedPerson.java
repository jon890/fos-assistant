package com.bifos.assistant.user.domain;

import com.bifos.assistant.shared.domain.AuditedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 들어와도 된다고 정한 사람이다. 이 표가 로그인의 유일한 근거라 비어 있으면 아무도 들어오지 못한다. 넣는 절차는 비공개 저장소가 갖는다.
 *
 * <p>실제로 들어온 적이 있는 사람은 {@code app_user} 가 갖는다. 허용한 시점에는 그 행이 아직 없으므로
 * 둘을 외래 키로 잇지 않고 메일 주소로만 잇는다.
 *
 * <p>목록에서 뺄 때 행을 지우지 않고 {@code enabled} 를 내린다. 이 저장소는 실행 기록이 가리키는 것을
 * 지우지 않는다.
 */
@Entity
@Table(name = "allowed_person")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AllowedPerson extends AuditedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "email", nullable = false, unique = true, length = 320)
    private String email;

    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    /** 두 사람이 같은 profile 을 쓰면 격리가 깨지므로 유일하다. */
    @Column(name = "hermes_profile", nullable = false, unique = true, length = 64)
    private String hermesProfile;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    /** 웹 로그인 성공만 적는다. 비면 로그인한 기록이 없다. */
    @Column(name = "last_login_at", updatable = false)
    private Instant lastLoginAt;

    /**
     * 정리를 예약한 시각이다. 비면 예약이 없다. 꺼진 사람에게만 적고 다시 켜면 비운다. 30일이 지나면 정리 작업이 사용자 데이터를 지우고, 이 칸을 비운 채 꺼진 줄을 남긴다
     * (ADR-20261101 / user-purge).
     */
    @Column(name = "purge_scheduled_at")
    private Instant purgeScheduledAt;


    private AllowedPerson(String email, String displayName, String hermesProfile) {
        this.email = normalizeEmail(email);
        this.displayName = displayName;
        this.hermesProfile = hermesProfile;
        this.enabled = true;
    }


    public static AllowedPerson of(String email, String displayName, String hermesProfile) {
        return new AllowedPerson(email, displayName, hermesProfile);
    }


    /**
     * 메일 주소를 표에 넣고 표에서 찾는 하나의 모양으로 맞춘다.
     *
     * <p>넣을 때와 찾을 때가 모두 이 함수를 지난다. 읽는 쪽에서만 맞추면 대문자가 섞인 주소가 중복 검사를
     * 빠져나가 같은 사람이 두 행으로 들어온다.
     */
    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }


    /** 들어오지 못하게 막는다. 행은 남는다. */
    public void disable() {
        this.enabled = false;
    }


    /**
     * 다시 들어올 수 있게 한다.
     *
     * <p>이미 만들어진 profile 과 에이전트는 그대로 두고 판정만 되돌린다. 막을 때 그 둘을 거두지 않기
     * 때문에 다시 켜는 데 되살릴 것이 없다.
     */
    public void enable() {
        this.enabled = true;
        this.purgeScheduledAt = null;
    }


    /**
     * 정리를 예약한다. 꺼진 사람만 예약할 수 있고, 이미 예약했으면 시각을 바꾸지 않는다.
     *
     * @throws IllegalStateException 켜져 있으면
     */
    public void schedulePurge(Instant now) {
        if (enabled) {
            throw new IllegalStateException("enabled person cannot be scheduled for purge");
        }
        if (purgeScheduledAt == null) {
            this.purgeScheduledAt = now;
        }
    }


    /** 정리 예약을 취소한다. 예약이 없으면 아무것도 하지 않는다. */
    public void cancelPurge() {
        this.purgeScheduledAt = null;
    }
}
