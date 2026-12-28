package com.bifos.assistant.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.subscription.application.service.CredentialOwnerNotices;
import com.bifos.assistant.subscription.application.service.ProviderCredentialExpiryNotice;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.infra.repository.ProviderCredentialRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 넣은 날로부터 선언의 수명에서 미리 알릴 일수를 뺀 날이 지난 토큰에 만료 미리 알림 하나를 남기는지 본다(Claude 구독 스펙 REQ9).
 *
 * <p>토큰 항목과 알림은 실제 빈이고, 시계와 그룹 모델 설정은 고정 값이다.
 */
@BackendIntegrationTest
class ProviderCredentialExpiryNoticeTest {

    private static final String PROVIDER = "personal-sub";
    private static final Instant NOW = Instant.parse("2027-11-01T00:00:00Z");

    @Autowired
    ProviderCredentialStore store;

    @Autowired
    ProviderCredentialRepository credentialRows;

    @Autowired
    ModelProviderDeclarations declarations;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    NotificationRepository notificationRows;

    @Autowired
    CredentialOwnerNotices ownerNotices;

    private final ModelSettingStore settings = mock(ModelSettingStore.class);
    private ProviderCredentialExpiryNotice check;


    @BeforeEach
    void setUp() {
        declare(365, 30);
        enable(true);
        check = new ProviderCredentialExpiryNotice(
            credentialRows, store, declarations, settings, users, ownerNotices, Clock.fixed(NOW, ZoneOffset.UTC));
    }


    private void declare(Integer lifetimeDays, Integer noticeBeforeDays) {
        ModelProviderDeclaration declaration = new ModelProviderDeclaration(
            PROVIDER, "개인 구독", "개인 구독 이름", "personal-sub-provider",
            List.of(new ModelProviderDeclaration.Model("m1", "M1", List.of("low"))), List.of(), true,
            new ModelProviderDeclaration.Credential("^sk-[a-z]+$", lifetimeDays, noticeBeforeDays, "만드는 방법", List.of()));
        doReturn(Optional.of(List.of(declaration))).when(declarations).current();
        doReturn(Optional.of(declaration)).when(declarations).find(PROVIDER);
    }


    @Test
    @DisplayName("수명이 없는 구독은 연결한 지 오래돼도 만료를 알리지 않는다")
    void skipsSubscriptionWithoutLifetime() {
        declare(null, null);
        Long connected = userWithToken(Duration.ofDays(3650));

        check.checkAll();

        assertThat(notifications(connected)).isZero();
        assertThat(store.read(connected).find(PROVIDER).orElseThrow().expiryNoticeAt()).isNull();
    }


    @Test
    @DisplayName("넣은 지 335일이 지난 토큰에 알림 하나를 남기고 다시 돌려도 늘지 않으며, 글에 선언 이름과 일수가 든다")
    void notifiesOnceAfterNoticeDay() {
        Long due = userWithToken(Duration.ofDays(335));

        check.checkAll();
        check.checkAll();

        assertThat(notifications(due)).isEqualTo(1);
        assertThat(store.read(due).find(PROVIDER).orElseThrow().expiryNoticeAt()).isNotNull();
        assertThat(notificationRows.findAll()).filteredOn(row -> row.userId().equals(due))
            .extracting(Notification::body).containsExactly("개인 구독 이름 토큰이 30일 뒤 끝나요. 자기 PC 에서 새로 만들어 넣어 주세요.");
    }


    @Test
    @DisplayName("334일이면 아직 알리지 않는다")
    void doesNotNotifyBeforeNoticeDay() {
        Long early = userWithToken(Duration.ofDays(334));

        check.checkAll();

        assertThat(notifications(early)).isZero();
    }


    @Test
    @DisplayName("관리자가 범주를 끈 동안과 거절됨 항목에는 알리지 않는다")
    void skipsDisabledCategoryAndRejectedToken() {
        Long rejected = userWithToken(Duration.ofDays(340));
        ProviderCredential item = store.read(rejected).find(PROVIDER).orElseThrow();
        store.put(rejected, item.rejected(NOW));
        Long disabled = userWithToken(Duration.ofDays(340));
        enable(false);

        check.checkAll();
        enable(true);
        check.checkAll();

        assertThat(notifications(disabled)).isEqualTo(1);
        assertThat(notifications(rejected)).isZero();
    }


    private void enable(boolean enabled) {
        List<ModelSetting.Stop> tiers = new ArrayList<>(ModelSetting.emptyTiers());
        tiers.set(0, new ModelSetting.Stop(ModelTier.values()[0], null, "m1", "low"));
        ModelSetting setting = new ModelSetting(ModelSetting.emptyTiers(), null, ModelSetting.empty().hidden(), null,
            Map.of(PROVIDER, new ModelSetting.PersonalCategory(enabled, tiers)));
        when(settings.read()).thenReturn(setting);
    }


    private Long userWithToken(Duration age) {
        Long id = users.save(AppUser.of("expiry-" + UUID.randomUUID() + "@example.com", "만료", 1L, UserRole.MEMBER)).id();
        store.put(id, ProviderCredential.saved(PROVIDER, 1L, "sealed", "sk-a", NOW.minus(age), UUID.randomUUID().toString()));
        return id;
    }


    private long notifications(Long userId) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = ?",
            Long.class, userId, NotificationKind.SUBSCRIPTION_TOKEN_EXPIRING.name());
        return count == null ? 0 : count;
    }
}
