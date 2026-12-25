package com.bifos.assistant.browser.login;

import com.bifos.assistant.shared.error.ApiException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.infra.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityTarget;

import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthAuto;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;
import com.bifos.assistant.browser.simpleauth.application.SavedIdentities;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import com.bifos.assistant.browser.login.infra.BrowserSiteCookies;
import com.bifos.assistant.browser.login.presentation.SavedLoginController;
import com.bifos.assistant.browser.loginguide.application.SavedLoginGuides;
import com.bifos.assistant.browser.loginguide.application.port.SiteGuides;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.memory.application.MemoryTexts;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybookEdits;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 「저장한 로그인」 경로가 HTTP 경계에서 돌려주는 모양과 주인 확인을 본다. 계약은 docs/features/browser/in-chat-login/design.md 의
 * 「PR2 목록 API」 다. 요청자는 인증 필터가 채우는 것과 같은 보안 문맥으로 넣고, 서비스는 실제 DB 와 데이터 key 로 돈다.
 */
@BackendIntegrationTest
class SavedLoginControllerTest {

    /** 합성 비밀번호다. 실제 계정과 상관없다. */
    private static final String PASSWORD = "synthetic-pw-" + UUID.randomUUID();
    /** 지어낸 주민등록번호 뒷자리와 생년월일 자리의 글이다. 실제 값의 모양이 아니다. */
    private static final String RRN_BACK = "fake-rrn-back-0000000";
    private static final String BIRTH = "fake-birth-000000";

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    SavedLoginWorkLogs workLogs;

    @Autowired
    UserBrowserRepository browsers;

    @Autowired
    BrowserLoginHold loginHold;

    @Autowired
    BrowserSiteCookies cookies;

    @Autowired
    ObjectProvider<UserBrowserService> browserService;

    @Autowired
    BrowserSavedLoginRepository repository;

    @Autowired
    BinaryCipher cipher;

    @Autowired
    Clock clock;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SavedLoginGuides guides;

    @Autowired
    ServicePlaybookEdits edits;

    @Autowired
    MemoryTexts texts;

    private final List<Long> userIds = new ArrayList<>();
    private final List<String> playbookSites = new ArrayList<>();


    @AfterEach
    void tearDown() {
        for (String site : playbookSites) {
            jdbc.update("DELETE FROM memory_revision WHERE memory_id IN (SELECT id FROM memory WHERE document_key LIKE ?)", site + "%");
            jdbc.update("DELETE FROM memory WHERE document_key LIKE ?", site + "%");
        }
        playbookSites.clear();
        for (Long id : userIds) {
            jdbc.update("DELETE FROM memory_revision WHERE memory_id IN (SELECT id FROM memory WHERE owner_user_id = ?)", id);
            jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", id);
            jdbc.update("DELETE FROM browser_saved_login WHERE user_id = ?", id);
        }
        userIds.clear();
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("목록은 값이 있는 줄과 지운 줄을 나눠 보이고, 아이디와 이름표, 상태, 기록을 주되 비밀번호는 어디에도 없다")
    void listsItemsAndDeleted() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        save(owner, "naver.com", "nid.naver.com", "kid-id");
        save(owner, "shop.example", "login.shop.example", "shop-id");
        jdbc.update("UPDATE browser_saved_login SET history = ? WHERE user_id = ? AND site = 'naver.com'",
            SavedLoginHistory.empty().add(SavedLoginEvent.FAILED, SavedLoginReason.WRONG_UNSURE, clock.instant()).toJson(),
            owner.id());
        savedLogins.setEnabled(owner.id(), SavedLoginKind.LOGIN, "shop.example", false);
        savedLogins.delete(owner.id(), SavedLoginKind.LOGIN, "shop.example");
        signIn(owner);

        String body = mvc(savedLogins).perform(get("/api/v1/browser/saved-logins"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.available").value(true))
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].site").value("naver.com"))
            .andExpect(jsonPath("$.items[0].siteName").value("네이버"))
            .andExpect(jsonPath("$.items[0].username").value("kid-id"))
            .andExpect(jsonPath("$.items[0].status").value("READY"))
            .andExpect(jsonPath("$.items[0].blocked").doesNotExist())
            .andExpect(jsonPath("$.items[0].enabled").value(true))
            .andExpect(jsonPath("$.items[0].savedAt").isNotEmpty())
            .andExpect(jsonPath("$.items[0].history[?(@.kind == 'FAILED')].result").value("wrong_unsure"))
            .andExpect(jsonPath("$.deleted.length()").value(1))
            .andExpect(jsonPath("$.deleted[0].site").value("shop.example"))
            .andExpect(jsonPath("$.deleted[0].siteName").value("shop.example"))
            .andExpect(jsonPath("$.deleted[0].enabled").value(false))
            .andExpect(jsonPath("$.deleted[0].username").doesNotExist())
            .andExpect(matchesContract("browser"))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain(PASSWORD).doesNotContain("password");
    }


    @Test
    @DisplayName("스위치와 지우기는 바뀐 목록을 돌려주고, 스위치를 끈 사이트를 지우면 목록에서 빠지고 지운 기록에 꺼진 채 남는다")
    void switchesAndDeletes() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        save(owner, "naver.com", "nid.naver.com", "kid-id");
        signIn(owner);
        MockMvc mvc = mvc(savedLogins);

        mvc.perform(patch("/api/v1/browser/saved-logins/naver.com").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].enabled").value(false))
            .andExpect(matchesContract("browser"));
        mvc.perform(delete("/api/v1/browser/saved-logins/naver.com"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(0))
            .andExpect(jsonPath("$.deleted[0].enabled").value(false))
            .andExpect(jsonPath("$.deleted[0].history[?(@.kind == 'DELETED')]").exists())
            .andExpect(matchesContract("browser"));
        mvc.perform(patch("/api/v1/browser/saved-logins/naver.com").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.deleted[0].enabled").value(true))
            .andExpect(matchesContract("browser"));
        mvc.perform(patch("/api/v1/browser/saved-logins/naver.com").contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(matchesContract("browser"));
    }


    @Test
    @DisplayName("방식만 있는 줄도 목록에 방식과 함께 보이고, PATCH 의 method 로 고를 거리 안에서 바꾸거나 지우며 다른 글과 잘못된 본문은 400 이다")
    void changesMethod() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        savedLogins.rememberProvider(owner.id(), "oliveyoung.co.kr", "www.oliveyoung.co.kr", LoginMethod.provider("카카오로 로그인", "카카오",
            List.of(new LoginMethod.Option("네이버", "네이버로 로그인"))).confirmedByUser());
        signIn(owner);
        MockMvc mvc = mvc(savedLogins);

        mvc.perform(get("/api/v1/browser/saved-logins"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].site").value("oliveyoung.co.kr"))
            .andExpect(jsonPath("$.items[0].username").value(""))
            .andExpect(jsonPath("$.items[0].method.kind").value("PROVIDER"))
            .andExpect(jsonPath("$.items[0].method.label").value("카카오로 로그인"))
            .andExpect(jsonPath("$.items[0].method.name").value("카카오"))
            .andExpect(jsonPath("$.items[0].method.options[1].label").value("네이버로 로그인"))
            .andExpect(jsonPath("$.items[0].history[0].result").value("method"))
            .andExpect(matchesContract("browser"));
        mvc.perform(patch("/api/v1/browser/saved-logins/oliveyoung.co.kr").contentType(MediaType.APPLICATION_JSON)
            .content("{\"method\":\"네이버로 로그인\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].method.name").value("네이버"))
            .andExpect(matchesContract("browser"));
        mvc.perform(patch("/api/v1/browser/saved-logins/oliveyoung.co.kr").contentType(MediaType.APPLICATION_JSON)
            .content("{\"method\":\"구글로 로그인\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(matchesContract("browser"));
        mvc.perform(patch("/api/v1/browser/saved-logins/oliveyoung.co.kr").contentType(MediaType.APPLICATION_JSON)
            .content("{\"method\":3}"))
            .andExpect(status().isBadRequest())
            .andExpect(matchesContract("browser"));
        mvc.perform(patch("/api/v1/browser/saved-logins/oliveyoung.co.kr").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":\"no\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(matchesContract("browser"));
        mvc.perform(patch("/api/v1/browser/saved-logins/oliveyoung.co.kr").contentType(MediaType.APPLICATION_JSON)
            .content("{\"method\":null}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(0))
            .andExpect(jsonPath("$.deleted[0].site").value("oliveyoung.co.kr"))
            .andExpect(matchesContract("browser"));
    }


    @Test
    @DisplayName("남의 사이트는 관리자라도 목록에 없고 바꾸거나 지우면 없는 것과 같은 404 이며 그 줄은 그대로다")
    void hidesOtherUsersRows() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        CurrentUser admin = user(UserRole.ADMIN);
        save(owner, "naver.com", "nid.naver.com", "kid-id");
        signIn(admin);
        MockMvc mvc = mvc(savedLogins);

        mvc.perform(get("/api/v1/browser/saved-logins"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(0))
            .andExpect(jsonPath("$.deleted.length()").value(0));
        mvc.perform(patch("/api/v1/browser/saved-logins/naver.com").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value(ErrorCode.SAVED_LOGIN_NOT_FOUND.name()));
        mvc.perform(delete("/api/v1/browser/saved-logins/naver.com"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value(ErrorCode.SAVED_LOGIN_NOT_FOUND.name()));

        assertThat(repository.findByUserIdAndSite(owner.id(), "naver.com").orElseThrow().hasValues()).isTrue();
        assertThat(repository.findByUserIdAndSite(owner.id(), "naver.com").orElseThrow().enabled()).isTrue();
    }


    @Test
    @DisplayName("기능이 꺼져도 목록과 스위치, 지우기는 되고 available 이 거짓이다")
    void worksWhenFeatureIsOff() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        save(owner, "naver.com", "nid.naver.com", "kid-id");
        signIn(owner);
        MockMvc mvc = mvc(new SavedLogins(
            new SavedLoginProperties(false, false), cipher, repository, clock, new TransactionTemplate(transactions), workLogs,
            browsers, loginHold, cookies, browserService, new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class))));

        mvc.perform(get("/api/v1/browser/saved-logins"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.available").value(false))
            .andExpect(jsonPath("$.items[0].username").value("kid-id"));
        mvc.perform(patch("/api/v1/browser/saved-logins/naver.com").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false}"))
            .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/browser/saved-logins/naver.com"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.deleted[0].site").value("naver.com"));
    }


    @Test
    @DisplayName("간편인증 줄은 이름, 휴대폰 뒤 네 자리, 앱 이름만 보이고 주민등록번호 뒷자리, 생년월일, 성별 숫자는 응답과 DB 원문에 없다")
    void listsIdentityWithoutSecrets() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        save(owner, "example.com", "login.example.com", "kid-id");
        SavedIdentities identities = identities(savedLogins);
        assertThat(identities.save(owner.id(), "example.com", "auth.example.com", identity())).isEqualTo(SaveOutcome.SAVED);
        signIn(owner);

        String body = mvc(savedLogins).perform(get("/api/v1/browser/saved-logins"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.items[0].kind").value("LOGIN"))
            .andExpect(jsonPath("$.items[0].identity").value(nullValue()))
            .andExpect(jsonPath("$.items[1].kind").value("SIMPLE_AUTH"))
            .andExpect(jsonPath("$.items[1].site").value("example.com"))
            .andExpect(jsonPath("$.items[1].identity.name").value("가짜이름"))
            .andExpect(jsonPath("$.items[1].identity.phoneLast4").value("1234"))
            .andExpect(jsonPath("$.items[1].identity.app").value("가짜톡"))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain(RRN_BACK, BIRTH, "0100000");
        String sealed = jdbc.queryForObject("SELECT identity_sealed FROM browser_saved_login WHERE user_id = ? AND kind = 'SIMPLE_AUTH'", String.class,
            owner.id());
        assertThat(sealed).isNotBlank().doesNotContain(RRN_BACK, BIRTH, "가짜이름", "01000001234");
    }


    @Test
    @DisplayName("저장한 본인 정보는 저장한 사이트에서만 꺼내고, 다른 사이트와 다른 사용자는 꺼내지 못한다")
    void opensIdentityOnlyForItsSite() {
        CurrentUser owner = user(UserRole.MEMBER);
        CurrentUser other = user(UserRole.MEMBER);
        SavedIdentities identities = identities(savedLogins);
        identities.save(owner.id(), "example.com", "auth.example.com", identity());

        assertThat(identities.target(owner.id(), "example.com")).map(SavedIdentityTarget::loginHost).contains("auth.example.com");
        assertThat(identities.target(owner.id(), "other.example")).isEmpty();
        assertThat(identities.open(owner.id(), null, "other.example")).isEmpty();
        assertThat(identities.open(other.id(), null, "example.com")).isEmpty();
        SimpleAuthValues opened = identities.open(owner.id(), null, "example.com").orElseThrow().values();
        assertThat(new String(opened.get("rrn_back").orElseThrow(), StandardCharsets.UTF_8)).isEqualTo(RRN_BACK);
    }


    @Test
    @DisplayName("저장한 본인 정보의 시도는 1시간 상한까지만 잡히고, 상한에 닿은 뒤와 저장한 줄이 없는 사이트는 잡히지 않는다")
    void reservesAttemptsOnlyUpToLimit() {
        CurrentUser owner = user(UserRole.MEMBER);
        SavedIdentities identities = identities(savedLogins);
        identities.save(owner.id(), "example.com", "auth.example.com", identity());

        assertThat(identities.reserveAttempt(owner.id(), "example.com", 2)).isTrue();
        assertThat(identities.reserveAttempt(owner.id(), "example.com", 2)).isTrue();
        assertThat(identities.reserveAttempt(owner.id(), "example.com", 2)).isFalse();
        assertThat(identities.reserveAttempt(owner.id(), "other.example", 2)).isFalse();
        assertThat(identities.target(owner.id(), "example.com")).map(SavedIdentityTarget::recentAttempts).contains(2);
    }


    @Test
    @DisplayName("결제에 넣을 휴대폰 번호와 생년월일은 그 사이트에 저장한 다른 칸과 호스트를 남긴 채 바뀌고, 모양이 틀리면 저장하지 않는다")
    void savesPaymentIdentityKeepingOtherFields() {
        CurrentUser owner = user(UserRole.MEMBER);
        SavedIdentities identities = identities(savedLogins);
        identities.save(owner.id(), "example.com", "auth.example.com", identity());

        assertThat(identities.saveForPayment(owner.id(), "example.com", "www.example.com", paymentIdentity("010-0000-5678", "1999-12-31"))).isEqualTo(SaveOutcome.REPLACED);
        assertThatThrownBy(() -> identities.saveForPayment(owner.id(), "example.com", "www.example.com", paymentIdentity("01000005678", "991231")))
            .isInstanceOf(ApiException.class);

        assertThat(identities.target(owner.id(), "example.com")).map(SavedIdentityTarget::loginHost).contains("auth.example.com");
        SimpleAuthValues opened = identities.open(owner.id(), null, "example.com").orElseThrow().values();
        assertThat(opened.get("phone")).hasValueSatisfying(value -> assertThat(value).asString(StandardCharsets.UTF_8).isEqualTo("01000005678"));
        assertThat(opened.get("birth")).hasValueSatisfying(value -> assertThat(value).asString(StandardCharsets.UTF_8).isEqualTo("19991231"));
        assertThat(opened.get("name")).hasValueSatisfying(value -> assertThat(value).asString(StandardCharsets.UTF_8).isEqualTo("가짜이름"));
        assertThat(identities.saveForPayment(owner.id(), "new.example", "www.new.example", paymentIdentity("01000005678", "19991231"))).isEqualTo(SaveOutcome.SAVED);
    }


    @Test
    @DisplayName("간편인증에서 여섯 자리로 저장한 생년월일을 결제용 여덟 자리로 바꿔 저장해도, 다음 간편인증 화면에는 여섯 자리가 들어간다")
    void fillsSixDigitsAfterSavingForPayment() {
        CurrentUser owner = user(UserRole.MEMBER);
        SavedIdentities identities = identities(savedLogins);
        identities.save(owner.id(), "example.com", "auth.example.com", new SimpleAuthValues(Map.of("app", "가짜톡".getBytes(StandardCharsets.UTF_8),
            "birth", "991231".getBytes(StandardCharsets.UTF_8))));
        assertThat(identities.saveForPayment(owner.id(), "example.com", "www.example.com", paymentIdentity("01000005678", "19991231"))).isEqualTo(SaveOutcome.REPLACED);
        var driver = mock(BrowserLoginDriver.class);
        var screens = mock(SimpleAuthScreens.class);
        var browser = BrowserKeys.browser(owner.id());
        var plan = new SimpleAuthPlan("auth.example.com", List.of(new SimpleAuthPlan.Target("sig-app", "가짜톡")),
            List.of(new SimpleAuthPlan.Field("birth", new SimpleAuthPlan.Target("sig-birth", "생년월일"), List.of(), 6)),
            new SimpleAuthPlan.Target("sig-submit", "인증 요청"), null);
        when(driver.open(browser, "STUCK")).thenReturn(Optional.of(new LoginTab("AUTH", "auth.example.com", () -> {
        }, "https://auth.example.com/simple", "STUCK")));
        List<String> filled = new ArrayList<>();
        when(screens.request(any(), any(), any(), any(), any())).thenAnswer(call -> {
            filled.add(new String(call.<SimpleAuthValues>getArgument(4).get("birth").orElseThrow(), StandardCharsets.UTF_8));
            return Optional.of(new SimpleAuthRequested(1001, "https://auth.example.com/simple", "F1", false));
        });

        assertThat(new SimpleAuths(driver, screens, identities, workLogs, mock(BrowserHumanHold.class), clock, mock(ApplicationEventPublisher.class))
            .auto(browser, UUID.randomUUID(), "example.com", plan, "STUCK", null)).isEqualTo(SimpleAuthAuto.REQUESTED);

        assertThat(filled).containsExactly("991231");
    }


    private static SimpleAuthValues paymentIdentity(String phone, String birth) {
        return new SimpleAuthValues(Map.of("phone", phone.getBytes(StandardCharsets.UTF_8), "birth", birth.getBytes(StandardCharsets.UTF_8)));
    }


    @Test
    @DisplayName("값을 꺼낸 뒤 끊은 본인 정보는 시도가 잡히지 않아 넣지 못한다")
    void doesNotReserveAttemptOnDisconnectedIdentity() {
        CurrentUser owner = user(UserRole.MEMBER);
        SavedIdentities identities = identities(savedLogins);
        identities.save(owner.id(), "example.com", "auth.example.com", identity());
        assertThat(identities.open(owner.id(), null, "example.com")).isPresent();

        savedLogins.delete(owner.id(), SavedLoginKind.SIMPLE_AUTH, "example.com");

        assertThat(identities.reserveAttempt(owner.id(), "example.com", 3)).isFalse();
    }


    @Test
    @DisplayName("같은 사이트의 로그인 줄과 간편인증 줄은 kind 로 따로 끄고 지운다")
    void changesAndDeletesByKind() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        save(owner, "example.com", "login.example.com", "kid-id");
        identities(savedLogins).save(owner.id(), "example.com", "auth.example.com", identity());
        signIn(owner);
        MockMvc mvc = mvc(savedLogins);

        mvc.perform(patch("/api/v1/browser/saved-logins/example.com").param("kind", "SIMPLE_AUTH").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].enabled").value(true))
            .andExpect(jsonPath("$.items[1].enabled").value(false));
        mvc.perform(patch("/api/v1/browser/saved-logins/example.com").param("kind", "SIMPLE_AUTH").contentType(MediaType.APPLICATION_JSON)
            .content("{\"method\":\"site\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/browser/saved-logins/example.com").param("kind", "SIMPLE_AUTH"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].kind").value("LOGIN"))
            .andExpect(jsonPath("$.deleted[0].kind").value("SIMPLE_AUTH"));
        assertThat(jdbc.queryForObject("SELECT identity_sealed FROM browser_saved_login WHERE user_id = ? AND kind = 'SIMPLE_AUTH'", String.class,
            owner.id())).isNull();
    }


    @Test
    @DisplayName("스위치를 끈 사이트의 본인 정보는 저장하지 않는다")
    void doesNotSaveIdentityWhenSwitchedOff() {
        CurrentUser owner = user(UserRole.MEMBER);
        SavedIdentities identities = identities(savedLogins);
        identities.save(owner.id(), "example.com", "auth.example.com", identity());
        savedLogins.setEnabled(owner.id(), SavedLoginKind.SIMPLE_AUTH, "example.com", false);

        assertThat(identities.save(owner.id(), "example.com", "auth.example.com", identity())).isEqualTo(SaveOutcome.DISABLED);
        assertThat(identities.target(owner.id(), "example.com")).isEmpty();
    }


    @Test
    @DisplayName("저장한 로그인 줄은 공용 작업 지식의 이름과 요약, 약관 첫 줄, 안전 줄을 guide 로 받고, 관리자가 요약을 고치면 다음 목록에 고친 글이 나온다")
    void listsGuideFromPublicPlaybook() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        CurrentUser admin = user(UserRole.ADMIN);
        String domain = syntheticDomain();
        String site = publicPlaybook(admin, domain, "상품을 찾아 비교해요");
        save(owner, domain, "login." + domain, "kid-id");
        savedLogins.rememberProvider(owner.id(), "shop.example", "login.shop.example",
            LoginMethod.provider("예시계정으로 로그인", "예시계정", domain, List.of()).confirmedByUser());
        signIn(owner);
        MockMvc mvc = mvc(savedLogins);

        mvc.perform(get("/api/v1/browser/saved-logins"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[?(@.site == '" + domain + "')].guide.abilities[0].name").value("예시 상점"))
            .andExpect(jsonPath("$.items[?(@.site == '" + domain + "')].guide.abilities[0].text").value("상품을 찾아 비교해요"))
            .andExpect(jsonPath("$.items[?(@.site == '" + domain + "')].guide.abilities[1].text")
                .value("다른 사이트에 " + domain + "로 로그인할 때도 이 계정을 써요"))
            .andExpect(jsonPath("$.items[?(@.site == '" + domain + "')].guide.notices[0]").value("이 상점은 약관으로 AI 접속을 막아요"))
            .andExpect(jsonPath("$.items[?(@.site == '" + domain + "')].guide.safety[*].id")
                .value(contains("CREDENTIALS_SEALED", "PAYMENT", "COOKIES_IN_PROFILE", "PROVIDER_PERSON_STEPS")))
            .andExpect(jsonPath("$.items[?(@.site == 'shop.example')].guide.abilities[0].name").value(contains(nullValue())))
            .andExpect(jsonPath("$.items[?(@.site == 'shop.example')].guide.notices.length()").value(0))
            .andExpect(jsonPath("$.items[?(@.site == 'shop.example')].guide.safety[*].id")
                .value(contains("PAYMENT", "COOKIES_IN_PROFILE")))
            .andExpect(matchesContract("browser"));

        var main = edits.read(site, PlaybookFormat.MAIN).file();
        edits.save(admin.id(), site, PlaybookFormat.MAIN, main.revision(), main.content().replace("상품을 찾아 비교해요", "고친 요약이에요"));

        mvc.perform(get("/api/v1/browser/saved-logins"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[?(@.site == '" + domain + "')].guide.abilities[0].text").value("고친 요약이에요"));
    }


    @Test
    @DisplayName("작업 지식을 읽지 못해도 목록, 스위치, 끊기는 200 이고 로그인 줄은 공통 글과 빈 알아 둘 점, 안전 줄을 그대로 받는다")
    void fallsBackWhenGuidesFail() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        save(owner, "naver.com", "nid.naver.com", "kid-id");
        save(owner, "shop.example", "login.shop.example", "shop-id");
        signIn(owner);
        SiteGuides broken = sites -> {
            throw new IllegalArgumentException("잘못된 작업 지식 파일: 합성");
        };
        MockMvc mvc = mvc(savedLogins, new SavedLoginGuides(broken, () -> false, repository));

        mvc.perform(get("/api/v1/browser/saved-logins"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].guide.abilities[0].name").value(nullValue()))
            .andExpect(jsonPath("$.items[0].guide.abilities[0].text").value("내 브라우저로 이 사이트에서 찾고 읽는 일을 도와요"))
            .andExpect(jsonPath("$.items[0].guide.notices.length()").value(0))
            .andExpect(jsonPath("$.items[0].guide.safety.length()").value(3))
            .andExpect(matchesContract("browser"));
        mvc.perform(patch("/api/v1/browser/saved-logins/naver.com").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].enabled").value(false))
            .andExpect(jsonPath("$.items[0].guide.abilities[0].text").value("내 브라우저로 이 사이트에서 찾고 읽는 일을 도와요"))
            .andExpect(matchesContract("browser"));
        mvc.perform(delete("/api/v1/browser/saved-logins/shop.example"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.deleted[0].site").value("shop.example"))
            .andExpect(jsonPath("$.deleted[0].guide").doesNotExist())
            .andExpect(matchesContract("browser"));
    }


    @Test
    @DisplayName("공용 작업 지식이 없는 사이트는 그 사용자의 개인 요령에 summary 절이 있어도 공통 글을 받는다")
    void ignoresPersonalTips() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        String domain = syntheticDomain();
        String site = PlaybookFormat.siteKey(domain, List.of()).orElseThrow();
        transactionsTemplate().executeWithoutResult(status -> texts.insert(Memory.document(owner.id(), MemoryCollection.TASK_KNOWLEDGE,
            site + "--summary", "할 수 있는 일", "개인 요령의 요약", Instant.now())));
        save(owner, domain, "login." + domain, "kid-id");
        signIn(owner);

        mvc(savedLogins).perform(get("/api/v1/browser/saved-logins"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].guide.abilities[0].text").value("내 브라우저로 이 사이트에서 찾고 읽는 일을 도와요"))
            .andExpect(jsonPath("$.items[0].guide.abilities.length()").value(1));
    }


    @Test
    @DisplayName("간편인증 줄은 간편인증 공통 글과 본인 정보 안전 줄 세 개를 받는다")
    void listsIdentityGuide() throws Exception {
        CurrentUser owner = user(UserRole.MEMBER);
        identities(savedLogins).save(owner.id(), "example.com", "auth.example.com", identity());
        signIn(owner);

        mvc(savedLogins).perform(get("/api/v1/browser/saved-logins"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].kind").value("SIMPLE_AUTH"))
            .andExpect(jsonPath("$.items[0].guide.abilities.length()").value(1))
            .andExpect(jsonPath("$.items[0].guide.notices.length()").value(0))
            .andExpect(jsonPath("$.items[0].guide.safety[*].id")
                .value(contains("IDENTITY_SEALED", "IDENTITY_THIS_SITE", "AUTH_APP_BY_PERSON")))
            .andExpect(matchesContract("browser"));
    }


    /** 공용 작업 지식이 없는 지어낸 등록 도메인이다. 테스트마다 달라 다른 테스트의 작업 지식과 섞이지 않는다. */
    private static String syntheticDomain() {
        return "guide" + UUID.randomUUID().toString().replace("-", "").substring(0, 10) + ".org";
    }


    /** 요약과 약관 절이 있는 합성 공용 작업 지식을 관리자 기능으로 만든다. 사이트 key 를 돌려준다. */
    private String publicPlaybook(CurrentUser admin, String domain, String summary) {
        String site = PlaybookFormat.siteKey(domain, List.of()).orElseThrow();
        playbookSites.add(site);
        edits.createDirectly(admin.id(), site, Map.of(
            "PLAYBOOK.md", "---\nsite: " + site + "\ntitle: 예시 상점\ndomains: [" + domain + "]\n---\n## 할 수 있는 일 {#summary}\n" + summary
                + "\n\n## 검색 {#search}\n검색 칸을 연다.\n\n## 약관 {#terms}\n이 상점은 약관으로 AI 접속을 막아요\n근거 줄\n",
            "references/access.md", "## 접근 {#access}\n첫 화면을 연다.\n",
            "references/flow.md", "## 흐름 {#flow}\n메뉴에서 고른다.\n",
            "references/blocks.md", "## 막힘 {#blocks}\n새로 열어 확인한다.\n",
            "references/handoff.md", "## 넘기기 {#handoff}\n확인이 필요하면 알린다.\n"));
        return site;
    }


    private TransactionTemplate transactionsTemplate() {
        return new TransactionTemplate(transactions);
    }


    /** 지어낸 본인 정보다. 실제 사람과 상관없다. */
    private static SimpleAuthValues identity() {
        Map<String, byte[]> values = new LinkedHashMap<>();
        values.put("app", "가짜톡".getBytes(StandardCharsets.UTF_8));
        values.put("name", "가짜이름".getBytes(StandardCharsets.UTF_8));
        values.put("birth", BIRTH.getBytes(StandardCharsets.UTF_8));
        values.put("gender_digit", "9".getBytes(StandardCharsets.UTF_8));
        values.put("rrn_back", RRN_BACK.getBytes(StandardCharsets.UTF_8));
        values.put("phone", "01000001234".getBytes(StandardCharsets.UTF_8));
        return new SimpleAuthValues(values);
    }


    private SavedIdentities identities(SavedLogins service) {
        return new SavedIdentities(service, cipher, repository, clock, new TransactionTemplate(transactions), workLogs,
            new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)));
    }


    private void save(CurrentUser owner, String site, String host, String username) {
        savedLogins.save(owner.id(), site, host, new LoginCredentials(
            username.getBytes(StandardCharsets.UTF_8), PASSWORD.getBytes(StandardCharsets.UTF_8)));
    }


    private CurrentUser user(UserRole role) {
        String email = "saved-login-api-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, role));
        userIds.add(user.id());
        return new CurrentUser(user.id(), email, email, 1L, role);
    }


    private MockMvc mvc(SavedLogins service) {
        return mvc(service, guides);
    }


    private MockMvc mvc(SavedLogins service, SavedLoginGuides guideService) {
        return MockMvcBuilders.standaloneSetup(new SavedLoginController(service, identities(service), guideService, new CurrentUserProvider()))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
