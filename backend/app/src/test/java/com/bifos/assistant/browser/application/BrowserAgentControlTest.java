package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.application.service.InstallationSettingStore;
import com.bifos.assistant.user.domain.entity.InstallationSetting;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** 두 스위치의 판정과 저장을 실제 DB 에서 본다(docs/features/browser/agent-browser/design.md 의 「PR1 스위치」). */
@BackendIntegrationTest
class BrowserAgentControlTest {

    // 다른 테스트가 남긴 자동 번호 사용자와 겹치지 않게 큰 번호를 쓴다
    private static final CurrentUser MEMBER = new CurrentUser(930_301L, "kid@example.com", "아이", 1L, UserRole.MEMBER);

    @Autowired
    UserBrowserRepository repository;

    @Autowired
    InstallationSettingStore settings;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    private final UserBrowserService browsers = mock(UserBrowserService.class);
    private BrowserAgentControl control;


    @BeforeEach
    void setUp() {
        jdbc.update("INSERT INTO app_user (id, email, display_name, group_id, role, created_at) VALUES (?, ?, ?, ?, 'MEMBER', CURRENT_TIMESTAMP)",
            MEMBER.id(), MEMBER.email(), "아이", MEMBER.groupId());
        clean();
        when(browsers.enabled()).thenReturn(true);
        control = new BrowserAgentControl(browsers, users, settings, Clock.systemUTC(), transactions);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM app_user WHERE id = ?", MEMBER.id());
        clean();
    }


    @Test
    @DisplayName("기능, 관리자, 사용자 스위치 순서로 판정한다")
    void decidesInOrder() {
        assertThat(control.status(MEMBER)).isEqualTo(AgentControlStatus.ALLOWED);
        control.setUser(MEMBER, false);
        assertThat(control.status(MEMBER)).isEqualTo(AgentControlStatus.USER_OFF);

        control.setUser(MEMBER, true);
        assertThat(control.status(MEMBER)).isEqualTo(AgentControlStatus.ALLOWED);

        control.setAdmin(MEMBER.groupId(), false);
        assertThat(control.status(MEMBER)).isEqualTo(AgentControlStatus.ADMIN_OFF);

        when(browsers.enabled()).thenReturn(false);
        assertThat(control.status(MEMBER)).isEqualTo(AgentControlStatus.FEATURE_OFF);
    }


    @Test
    @DisplayName("브라우저를 삭제하거나 오래된 사용자 엔티티를 저장해도 끈 값은 남는다")
    void entitySaveDoesNotResetSwitch() {
        UserBrowser saved = repository.saveAndFlush(UserBrowser.create(MEMBER.id(), "p301", Instant.now()));
        var loaded = users.findById(MEMBER.id()).orElseThrow();
        control.setUser(MEMBER, false);

        users.saveAndFlush(loaded);
        repository.deleteById(saved.id());

        assertThat(control.userEnabled(MEMBER.id())).isFalse();
    }


    @Test
    @DisplayName("관리자 줄을 읽지 못하면 끈 것으로 본다")
    void unreadableAdminSettingIsOff() {
        settings.write(MEMBER.groupId(), InstallationSetting.BROWSER_AGENT_CONTROL, "{not json");
        assertThat(control.adminAllowed(MEMBER.groupId())).isFalse();

        settings.write(MEMBER.groupId(), InstallationSetting.BROWSER_AGENT_CONTROL, "{\"version\":2,\"enabled\":true}");
        assertThat(control.adminAllowed(MEMBER.groupId())).isFalse();
    }


    private void clean() {
        jdbc.update("DELETE FROM user_browser");
        jdbc.update("DELETE FROM group_setting WHERE setting_key = 'BROWSER_AGENT_CONTROL'");
    }
}
