package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bifos.assistant.agent.application.ToolsetVisibilityService;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.cache.RefreshableCaches;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.CacheTestSupport;
import com.bifos.assistant.user.domain.entity.InstallationSetting;
import com.bifos.assistant.user.infra.repository.InstallationSettingRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@BackendIntegrationTest
class ToolsetVisibilityTest {
    private static final Long GROUP_ID = 9_000_000_061L;
    private final CurrentUser admin = new CurrentUser(1L, "admin@example.com", "관리자", GROUP_ID, UserRole.ADMIN);

    @Autowired
    ToolsetVisibilityService visibility;

    @Autowired
    InstallationSettingRepository settings;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    RefreshableCaches caches;

    @Autowired
    HermesToolsetClient toolsets;


    @AfterEach
    void cleanUp() {
        transactions.executeWithoutResult(status -> {
            settings.deleteById(InstallationSetting.TOOLSET);
        });
    }


    @Test
    @DisplayName("줄이 없으면 모두 보이고 숨김 목록은 중복 없이 저장되며 다시 저장하면 통째로 바뀐다")
    void replacesHiddenNames() {
        assertThat(visibility.hidden()).isEmpty();
        visibility.save(admin, List.of("spotify", "discord", "spotify"));
        assertThat(visibility.hidden()).containsExactlyInAnyOrder("spotify", "discord");
        visibility.save(admin, List.of("web"));
        assertThat(visibility.hidden()).containsExactly("web");
        visibility.save(admin, List.of());
        assertThat(visibility.hidden()).isEmpty();
        verifyNoInteractions(toolsets);
    }


    @Test
    @DisplayName("잘못된 이름과 일반 사용자의 저장은 거절하고 기존 숨김을 보존한다")
    void rejectsInvalidAndUnauthorizedSavesWithoutChangingSettings() {
        visibility.save(admin, List.of("spotify"));
        assertThatThrownBy(() -> visibility.save(admin, List.of("memory")))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        CurrentUser member = new CurrentUser(2L, "member@example.com", "사용자", GROUP_ID, UserRole.MEMBER);
        assertThatThrownBy(() -> visibility.save(member, List.of()))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(visibility.hidden()).containsExactly("spotify");
        verifyNoInteractions(toolsets);
    }


    @Test
    @DisplayName("저장은 이름 순에 중복 없는 버전 1 JSON 한 줄로 남고 TOOLSET 줄만 쓴다")
    void storesSortedDistinctNamesAsOneToolsetRow() {
        visibility.save(admin, List.of("spotify", "discord", "spotify"));
        InstallationSetting row = settings.findById(InstallationSetting.TOOLSET).orElseThrow();
        assertThat(row.settingValue()).isEqualTo("{\"version\":1,\"hidden\":[\"discord\",\"spotify\"]}");
        assertThat(settings.findById(InstallationSetting.MODEL)).isEmpty();
    }


    @Test
    @DisplayName("기존 숨김 설정에 내장 위임이 남아 있어도 숨김 목록을 읽고 다른 도구를 저장할 수 있다")
    void dropsRetiredDelegationFromHiddenToolsets() {
        transactions.executeWithoutResult(status -> settings.save(InstallationSetting.of(InstallationSetting.TOOLSET,
            "{\"version\":1,\"hidden\":[\"delegation\",\"web\"]}",
            Instant.parse("2026-12-16T00:00:00Z"))));

        assertThat(visibility.hidden()).containsExactly("web");

        visibility.save(admin, List.of("delegation", "web", "spotify"));

        assertThat(settings.findById(InstallationSetting.TOOLSET).orElseThrow().settingValue())
            .isEqualTo("{\"version\":1,\"hidden\":[\"spotify\",\"web\"]}");
        verifyNoInteractions(toolsets);
    }


    @Test
    @DisplayName("모르는 버전이거나 형식이 깨진 값은 숨김이 없는 것으로 보지 않고 오류로 올린다")
    void failsLoudlyOnUnreadableStoredValue() {
        transactions.executeWithoutResult(status -> settings.save(InstallationSetting.of(InstallationSetting.TOOLSET, "{\"version\":99,\"hidden\":[]}", Instant.parse("2026-11-02T00:00:00Z"))));
        assertThatThrownBy(() -> visibility.hidden()).isInstanceOf(IllegalStateException.class);
        transactions.executeWithoutResult(status -> settings.findById(InstallationSetting.TOOLSET)
            .orElseThrow()
            .change("not json", Instant.parse("2026-11-02T00:00:00Z")));
        CacheTestSupport.clear(caches);
        assertThatThrownBy(() -> visibility.hidden()).isInstanceOf(IllegalStateException.class);
        transactions.executeWithoutResult(status -> settings.findById(InstallationSetting.TOOLSET)
            .orElseThrow()
            .change("{\"version\":1}", Instant.parse("2026-11-02T00:00:00Z")));
        CacheTestSupport.clear(caches);
        assertThatThrownBy(() -> visibility.hidden()).isInstanceOf(IllegalStateException.class);
        transactions.executeWithoutResult(status -> settings.findById(InstallationSetting.TOOLSET)
            .orElseThrow()
            .change("null", Instant.parse("2026-11-02T00:00:00Z")));
        CacheTestSupport.clear(caches);
        assertThatThrownBy(() -> visibility.hidden()).isInstanceOf(IllegalStateException.class);
    }
}
