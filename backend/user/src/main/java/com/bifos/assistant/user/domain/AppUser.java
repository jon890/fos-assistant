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

/**
 * 실제로 들어온 적이 있는 사용자다. 그룹의 첫 사용자가 {@code ADMIN} 이고 그 뒤로는 {@code MEMBER} 다.
 *
 * <p>{@code insertable = false} 나 {@code updatable = false} 인 칸은 전용 쿼리로만 쓴다. 먼저 읽어 둔 엔티티를 뒤에 저장하면서 옛 값으로 덮지 않게 하려는
 * 것이다. 읽은 값의 일부만 바꾸는 {@code push_devices}, {@code provider_credentials}, 프로필 칸은 쓰는 쪽이 사용자 줄을 먼저 잠근다.
 */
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

    /** 범주까지 둘 다 비면 고른 적이 없어 그룹 기본값을 따른다. 두 칸은 {@code AppUserRepository.updateModelDefault} 가 한 문장으로 함께 바꾼다. */
    @Column(name = "model_default_tier", length = 16)
    @Getter
    private String modelDefaultTier;

    /** 사용자가 마지막으로 고른 범주의 provider 선언 id 다. 이 칸만 비면 공용 범주를 고른 것이다. 모두 빈 공용 범주를 골라도 칸 이름은 남긴다. */
    @Column(name = "model_default_category", length = 64)
    @Getter
    private String modelDefaultCategory;

    /** 사용자가 비서의 브라우저 사용을 끈 시각이다. 비면 쓸 수 있다. 브라우저를 지워도 남는다. */
    @Column(name = "browser_agent_off_at", insertable = false, updatable = false)
    private Instant browserAgentOffAt;

    /** 비면 기기가 없다. 관리자가 접근을 끄면 비운다. */
    @Column(name = "push_devices", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String pushDevices;

    /** 비면 조용한 시간의 처음 값(켜짐, 22:00~07:00)을 쓴다. 시각은 서비스 시간대의 {@code HH:mm} 이다. */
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

    /** 프로필 다섯 칸의 값과 상태다. 비면 모든 칸이 비었다. {@code userProfileKeyId} 가 비면 평문이고, 있으면 그 데이터 key 로 암호화한 글이다. */
    @Column(name = "user_profile_text", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String userProfileText;

    @Column(name = "user_profile_key_id", insertable = false, updatable = false)
    private Long userProfileKeyId;

    /** 비면 처음 나누기를 아직 시작하지 않았다. {@code seed.state} 가 {@code DONE} 이어야 프로필이 켜진다. 개인 사실이 없어 평문이다. */
    @Column(name = "user_profile_progress", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String userProfileProgress;

    /**
     * 배포 뒤 확인과 품질 평가가 쓰는 평가 전용 사용자인가. 그룹마다 많아야 하나다. 참이면 구글 로그인을 하지 않고 일반 화면과 집계에서 빠진다. 운영 쪽이 만든 토큰과 웹
     * 세션으로는 들어온다. {@code AppUserRepository.markEvaluation} 으로만 켜고 끄는 길은 두지 않는다.
     */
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
