package com.bifos.assistant.user.domain;

import com.bifos.assistant.shared.domain.AuditedEntity;
import com.bifos.assistant.shared.domain.type.UserRole;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.ColumnDefault;

@Entity
@Table(name = "app_user")
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AppUser extends AuditedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter
    private Long id;

    @Column(name = "email", nullable = false, unique = true, length = 320)
    @Getter
    private String email;

    @Column(name = "display_name", nullable = false, length = 100)
    @Getter
    private String displayName;

    @Column(name = "group_id", nullable = false)
    @Getter
    private Long groupId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    @Getter
    private UserRole role;

    @Column(name = "model_default_tier", length = 16)
    @Getter
    private String modelDefaultTier;

    /** 비면 공용 범주다. */
    @Column(name = "model_default_category", length = 64)
    @Getter
    private String modelDefaultCategory;

    /** 비면 비서가 브라우저를 쓸 수 있다. */
    @Column(name = "browser_agent_off_at", insertable = false, updatable = false)
    private Instant browserAgentOffAt;

    /** 비면 기기가 없다. */
    @Column(name = "push_devices", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String pushDevices;

    /** 비면 조용한 시간의 처음 값을 쓴다. */
    @Column(name = "push_settings", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String pushSettings;

    /** 비면 고른 적이 없다. */
    @Column(name = "theme_pack", length = 32, updatable = false)
    @Getter
    private String themePack;

    /** 비면 고른 적이 없다. */
    @Column(name = "avatar_pack", length = 32, updatable = false)
    @Getter
    private String avatarPack;

    /** 비면 개인 구독 토큰이 없다. */
    @Column(name = "provider_credentials", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String providerCredentials;

    /** {@code userProfileKeyId} 가 비면 평문이고, 있으면 그 데이터 key 로 암호화한 글이다. */
    @Column(name = "user_profile_text", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String userProfileText;

    @Column(name = "user_profile_key_id", insertable = false, updatable = false)
    private Long userProfileKeyId;

    @Column(name = "user_profile_progress", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String userProfileProgress;

    /** 평가 전용 사용자인가. 참이면 구글 로그인을 하지 않고 일반 화면과 집계에서 빠진다. */
    @Getter
    @ColumnDefault("false")
    @Column(name = "evaluation", nullable = false, insertable = false, updatable = false)
    private boolean evaluation;

    /** 하루 한도다. 백만분의 1달러 단위이고, 비면 서버 설정의 기본값이다. */
    @Column(name = "daily_quota_micros", insertable = false, updatable = false)
    private Long dailyQuotaMicros;


    private AppUser(String email, String displayName, Long groupId, UserRole role) {
        this.email = email;
        this.displayName = displayName;
        this.groupId = groupId;
        this.role = role;
    }


    public static AppUser of(String email, String displayName, Long groupId, UserRole role) {
        return new AppUser(email, displayName, groupId, role);
    }


    public boolean isAdmin() {
        return role == UserRole.ADMIN;
    }


    public void rename(String displayName) {
        this.displayName = displayName;
    }
}
