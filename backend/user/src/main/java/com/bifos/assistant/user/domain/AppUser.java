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
import lombok.Getter;
import lombok.experimental.Accessors;
import org.hibernate.annotations.ColumnDefault;

@Entity
@Table(name = "app_user")
@Accessors(fluent = true)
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
    @Accessors(fluent = true)
    private String modelDefaultTier;

    /** 사용자가 마지막으로 고른 모델 범주다. 비면 공용 범주다. 기본 단계와 짝으로 전용 갱신만 바꾼다. */
    @Column(name = "model_default_category", length = 64)
    @Getter
    @Accessors(fluent = true)
    private String modelDefaultCategory;

    /** 비서의 브라우저 사용을 끈 시각이다. 전용 갱신으로만 바꾼다. */
    @Column(name = "browser_agent_off_at", insertable = false, updatable = false)
    private Instant browserAgentOffAt;

    /** 예약 작업의 쓰기를 영구로 켠 시각이다. 비어 있으면 꺼져 있다. 전용 갱신으로만 바꾼다. */
    @Column(name = "scheduled_write_on_at", insertable = false, updatable = false)
    private Instant scheduledWriteOnAt;

    // 웹 푸시 기기 목록 JSON 이다(ADR-20261120 / web-push). 일반 사용자 저장으로 덮지 않도록 넣기와 고치기에서 빼고 getter 를 두지 않는다.
    // 읽기와 쓰기는 PushDeviceRepository 의 전용 쿼리로만 한다. 검사의 create-drop 스키마가 같은 칸을 갖도록 매핑한다.
    @Column(name = "push_devices", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String pushDevices;

    // 조용한 시간을 담은 알림 설정 JSON 이다(docs/features/proactive/attention/design.md 「저장」). 웹 푸시 기기와 같은 까닭으로 넣기와 고치기에서 빼고
    // getter 를 두지 않는다. 읽기와 쓰기는 PushSettingsRepository 의 전용 쿼리로만 한다.
    @Column(name = "push_settings", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String pushSettings;

    // 사이트마다 한 번 보인 안내 JSON 이다(docs/features/browser/login-keep/design.md 「사이트마다 한 번의 기록」). 웹 푸시 기기와 같은 까닭으로 넣기와
    // 고치기에서 빼고 getter 를 두지 않는다. 읽기와 쓰기는 SiteNoticeRepository 의 전용 쿼리로만 한다.
    @Column(name = "site_notices", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String siteNotices;

    // 맡은 구매가 사이트마다 이른 단계 JSON 이다(docs/features/connectors/purchase-site-reach/design.md 「저장」). 웹 푸시 기기와 같은 까닭으로 넣기와
    // 고치기에서 빼고 getter 를 두지 않는다. 읽기와 쓰기는 PurchaseReachRepository 의 전용 쿼리로만 한다.
    @Column(name = "purchase_reach", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String purchaseReach;

    // 고른 화면의 테마 팩 이름이다(docs/features/platform/ui-redesign/design.md 「저장 API(2단계)」). 웹 푸시 기기와 같은 까닭으로 넣기와 고치기에서 빼고
    // getter 를 두지 않는다. 읽기와 쓰기는 ThemePackRepository 의 전용 쿼리로만 한다.
    @Column(name = "theme_pack", length = 32, insertable = false, updatable = false)
    private String themePack;

    // 개인 구독 토큰 항목 JSON 이다(Claude 구독 설계 「토큰 보관」). 웹 푸시 기기와 같은 까닭으로 넣기와 고치기에서 빼고 getter 를 두지 않는다.
    // 읽기와 쓰기는 ProviderCredentialRepository 의 전용 쿼리로만 한다. 검사의 create-drop 스키마가 같은 칸을 갖도록 매핑한다.
    @Column(name = "provider_credentials", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String providerCredentials;

    // 사용자 프로필과 그 진행 상태다(docs/features/memory/user-profile/design.md 의 「저장(PR1)」). 같은 까닭으로 넣기와 고치기에서 빼고 getter 를 두지 않는다.
    // 읽기와 쓰기는 UserProfileRepository 의 전용 쿼리로만 한다. 검사의 create-drop 스키마가 같은 칸을 갖도록 매핑한다.
    @Column(name = "user_profile_text", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String userProfileText;

    @Column(name = "user_profile_key_id", insertable = false, updatable = false)
    private Long userProfileKeyId;

    @Column(name = "user_profile_progress", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String userProfileProgress;

    /**
     * 평가 전용 사용자인가(docs/features/admin/agent-quality/design.md 의 「평가 전용 사용자」). 참이면 구글 로그인을 하지 않고(일반 토큰과 웹 세션으로는
     * 들어온다) 일반 화면과 집계에서 빠진다. 먼저 읽어 둔 사용자를 저장해도 덮지 않도록 넣기와 고치기에서 빼고 {@code AppUserRepository.markEvaluation} 으로만 바꾼다.
     */
    @Getter
    @ColumnDefault("false")
    @Column(name = "evaluation", nullable = false, insertable = false, updatable = false)
    private boolean evaluation;

    // 관리자가 정한 하루 한도다. 백만분의 1달러 단위이고, 비면 서버 설정의 기본값이다(docs/features/admin/usage-daily-quota/design.md 의 "저장"). 먼저 읽어 둔
    // 사용자를 저장해도 옛 한도로 덮지 않도록 넣기와 고치기에서 빼고 getter 를 두지 않는다. 읽기와 쓰기는 DailyQuotaRepository 의 전용 쿼리로만 한다.
    @Column(name = "daily_quota_micros", insertable = false, updatable = false)
    private Long dailyQuotaMicros;


    protected AppUser() {}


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
