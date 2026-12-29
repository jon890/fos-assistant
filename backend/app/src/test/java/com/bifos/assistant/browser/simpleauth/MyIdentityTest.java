package com.bifos.assistant.browser.simpleauth;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuthJudge;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthJudged;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.simpleauth.application.HeldIdentities;
import com.bifos.assistant.browser.simpleauth.application.SavedIdentities;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthAuto;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState.Step;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityKind;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityCarrier;
import com.bifos.assistant.browser.simpleauth.presentation.MyIdentityController;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사람마다 한 벌인 본인 정보를 실제 DB 와 데이터 key 로 저장하고, 처음 쓰는 사이트의 간편인증이 묻지 않고 요청까지 가는지 본다. 브라우저만 대역이다. 값은 모두 지어낸
 * 것이다.
 */
@BackendIntegrationTest
class MyIdentityTest {

    private static final String PATH = "/api/v1/me/identity";
    private static final String STUCK = "STUCK1";
    private static final String BIRTH = "19990102";
    private static final String RRN_BACK = "0000009";
    private static final SimpleAuthPlan.Target TARGET = new SimpleAuthPlan.Target("sig", "칸");
    private static final Set<IdentityCarrier> EVERY = EnumSet.allOf(IdentityCarrier.class);

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    SavedLoginWorkLogs workLogs;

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

    private final SimpleAuthScreens screens = mock(SimpleAuthScreens.class);
    private SavedIdentities identities;
    private Long owner;


    @BeforeEach
    void setUp() {
        identities = identities(workLogs);
        String email = "identity-" + UUID.randomUUID() + "@example.com";
        owner = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER)).id();
        CurrentUser user = new CurrentUser(owner, email, email, 1L, UserRole.MEMBER);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    private SavedIdentities identities(SavedLoginWorkLogs logs) {
        return new SavedIdentities(savedLogins, cipher, repository, clock, new TransactionTemplate(transactions), logs);
    }


    private MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(new MyIdentityController(identities, new CurrentUserProvider()))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }


    private static SimpleAuthValues values(String... pairs) {
        Map<String, byte[]> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put(pairs[i], pairs[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return new SimpleAuthValues(values);
    }


    private static SimpleAuthValues full() {
        return values("app", "가짜톡", "name", "가짜이름", "birth", BIRTH, "gender_digit", "1", "rrn_back", RRN_BACK, "phone", "010-0000-1234", "carrier", "SKT");
    }


    private SaveOutcome save(String site, SimpleAuthValues values) {
        return identities.save(owner, site, values, EVERY, false, clock.instant());
    }


    /** 그 사이트의 인증 화면이다. 요청하면 승인 기다림이 된다. */
    private SimpleAuths screen(String host, SimpleAuthPlan plan) {
        // 요청 뒤의 화면은 요청이 나간 것으로 판단한다
        return screen(host, plan, mock(SimpleAuthJudge.class, call -> new SimpleAuthJudged(SimpleAuthJudged.Outcome.SENT, "")));
    }


    private SimpleAuths screen(String host, SimpleAuthPlan plan, SimpleAuthJudge judge) {
        when(screens.adopt(browser(owner), STUCK, host)).thenReturn(Optional.of(new LoginTab(STUCK, host, () -> {
        }, "https://" + host + "/auth", STUCK)));
        when(screens.request(eq(browser(owner)), any(), eq(plan), anyString(), any()))
            .thenReturn(Optional.of(new SimpleAuthRequested(1, "https://" + host + "/auth", "F1", false)));
        when(screens.after(eq(browser(owner)), any(), any(), anyBoolean())).thenReturn(Optional.of(new LoginScreenDigest(List.of(), List.of())));
        return new SimpleAuths(screens, judge, identities, workLogs, new HeldIdentities(clock), clock, mock(ApplicationEventPublisher.class));
    }


    private static SimpleAuthPlan plan(String host, SimpleAuthPlan.Field... fields) {
        return new SimpleAuthPlan(host, List.of(new SimpleAuthPlan.Target("a1", "가짜톡"), new SimpleAuthPlan.Target("a2", "가짜패스")), List.of(fields), TARGET, null);
    }


    private static SimpleAuthPlan.Field field(String kind) {
        return new SimpleAuthPlan.Field(kind, TARGET, List.of());
    }


    /** 요청에 넣은 값은 요청이 끝나면 지워지므로 넣는 순간에 글로 옮겨 둔다. */
    private Map<String, String> captureFilled(SimpleAuthPlan plan, String host) {
        Map<String, String> filled = new LinkedHashMap<>();
        when(screens.request(eq(browser(owner)), any(), eq(plan), anyString(), any())).thenAnswer(call -> {
            SimpleAuthValues given = call.getArgument(4);
            given.fields().forEach(kind -> filled.put(kind, new String(given.get(kind).orElseThrow(), StandardCharsets.UTF_8)));
            return Optional.of(new SimpleAuthRequested(1, "https://" + host + "/auth", "F1", false));
        });
        return filled;
    }


    @Test
    @DisplayName("한 사이트에서 저장한 본인 정보로 처음 쓰는 다른 사이트의 간편인증이 묻지 않고 요청까지 간다")
    void fillsAnotherSiteWithoutAsking() {
        String host = "cert.other.example";
        SimpleAuthPlan plan = plan(host, field("name"), new SimpleAuthPlan.Field("birth", TARGET, List.of(), 6), field("phone"),
            new SimpleAuthPlan.Field("carrier", TARGET, List.of("SK텔레콤", "KT", "LG U+")));
        assertThat(save("first.example", full())).isEqualTo(SaveOutcome.SAVED);
        SimpleAuths auths = screen(host, plan);
        Map<String, String> filled = captureFilled(plan, host);

        assertThat(auths.auto(browser(owner), UUID.randomUUID(), "other.example", plan, STUCK, null)).isEqualTo(SimpleAuthAuto.REQUESTED);

        assertThat(filled).containsEntry("name", "가짜이름").containsEntry("birth", "990102").containsEntry("phone", "01000001234")
            .containsEntry("carrier", "SK텔레콤");
        assertThat(summaries()).anyMatch(summary -> summary.contains("other.example") && summary.contains("본인 정보를 꺼냈다"))
            .noneMatch(summary -> summary.contains("가짜이름") || summary.contains("01000001234"));
    }


    @Test
    @DisplayName("빈 칸만 카드로 묻고, 받은 칸은 한 벌에 더해져 그다음 사이트에서는 묻지 않는다")
    void asksOnlyEmptyFieldsAndKeepsThem() {
        String host = "cert.other.example";
        SimpleAuthPlan plan = plan(host, field("name"), field("phone"));
        save("first.example", values("app", "가짜톡", "name", "가짜이름"));
        SimpleAuths auths = screen(host, plan);
        UUID card = UUID.randomUUID();

        assertThat(auths.auto(browser(owner), card, "other.example", plan, STUCK, null)).isEqualTo(SimpleAuthAuto.NOT_SENT);
        SimpleAuthCardState asked = auths.view(browser(owner), card, "other.example", plan);
        assertThat(asked.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactly("phone");
        assertThat(asked.apps()).isEmpty();

        auths.submit(browser(owner), card, "other.example", plan, STUCK, values("phone", "01000001234"), null, null);
        assertThat(auths.view(browser(owner), card, "other.example", plan).step()).as("승인을 기다리는 동안 이미 저장했다").isEqualTo(Step.APPROVAL);
        auths.end(card, true);

        assertThat(auths.auto(browser(owner), UUID.randomUUID(), "third.example", plan, STUCK, null)).isEqualTo(SimpleAuthAuto.REQUESTED);
    }


    @Test
    @DisplayName("주민등록번호 뒷자리는 저장하지 않아, 묻는 사이트에서는 그 칸만 다시 묻는다")
    void asksResidentNumberEveryTime() {
        String host = "cert.other.example";
        SimpleAuthPlan plan = plan(host, field("name"), field("rrn_back"));
        save("first.example", full());
        SimpleAuths auths = screen(host, plan);
        UUID card = UUID.randomUUID();

        assertThat(auths.auto(browser(owner), card, "other.example", plan, STUCK, null)).isEqualTo(SimpleAuthAuto.NOT_SENT);
        assertThat(auths.view(browser(owner), card, "other.example", plan).fields()).extracting(SimpleAuthCardState.Field::kind).containsExactly("rrn_back");
        assertThat(identities.open(owner, null, "other.example").orElseThrow().values().fields()).doesNotContain("rrn_back");
    }


    @Test
    @DisplayName("지우거나 끈 본인 정보는 어느 사이트에서도 꺼내지 않고 브라우저에 넣지 않는다")
    void doesNotUseDeletedOrDisabled() {
        SimpleAuthPlan plan = plan("cert.other.example", field("name"));
        SimpleAuths auths = screen("cert.other.example", plan);
        save("first.example", full());

        identities.setEnabled(owner, false);
        assertThat(auths.auto(browser(owner), UUID.randomUUID(), "other.example", plan, STUCK, null)).isEqualTo(SimpleAuthAuto.NOT_SENT);
        assertThat(save("first.example", full())).isEqualTo(SaveOutcome.DISABLED);

        identities.setEnabled(owner, true);
        identities.delete(owner);
        assertThat(auths.auto(browser(owner), UUID.randomUUID(), "other.example", plan, STUCK, null)).isEqualTo(SimpleAuthAuto.NOT_SENT);
        assertThat(identities.open(owner, null, "first.example")).isEmpty();
        verify(screens, never()).request(any(), any(), any(), any(), any());
        assertThat(sealed()).containsOnlyNulls();
    }


    @Test
    @DisplayName("값을 꺼낸 뒤 지우거나 끄면 시도가 잡히지 않아 넣지 못하고, 승인을 기다리는 동안 지운 한 벌은 늦은 저장으로 되살아나지 않는다")
    void deletedIdentityDoesNotComeBack() {
        save("first.example", full());
        Instant received = clock.instant();
        assertThat(identities.open(owner, null, "other.example")).isPresent();
        identities.delete(owner);

        assertThat(identities.reserveAttempt(owner, "other.example", 3)).isFalse();
        assertThat(identities.save(owner, "other.example", full(), EVERY, false, received)).isEqualTo(SaveOutcome.CHANGED);
        assertThat(sealed()).containsOnlyNulls();
        assertThat(save("other.example", full())).isEqualTo(SaveOutcome.SAVED);
    }


    @Test
    @DisplayName("승인을 기다리는 동안 프로필에서 고친 칸은 늦은 카드 저장이 덮지 않고, 고치지 않은 칸만 더한다")
    void lateSaveKeepsProfileEdit() {
        save("first.example", values("name", "가짜이름", "phone", "01000001234"));
        Instant received = clock.instant();
        assertThat(identities.save(owner, null, values("phone", "01000005678"), EVERY, false, null).stored()).isTrue();

        assertThat(identities.save(owner, "other.example", values("phone", "01000001234", "birth", BIRTH), EVERY, false, received).stored()).isTrue();
        assertThat(identities.save(owner, "other.example", values("phone", "01000001234"), EVERY, false, received)).isEqualTo(SaveOutcome.CHANGED);

        assertThat(identities.view(owner)).satisfies(view -> {
            assertThat(view.phoneLast4()).isEqualTo("5678");
            assertThat(view.saved()).hasSize(3);
        });
        assertThat(save("other.example", values("phone", "01000001234")).stored()).as("고친 뒤 새로 받은 값은 저장한다").isTrue();
        assertThat(identities.view(owner).phoneLast4()).isEqualTo("1234");
    }


    @Test
    @DisplayName("이름표가 너무 긴 인증 앱은 저장하지 않아, 함께 저장한 나머지 본인 정보를 계속 꺼낼 수 있다")
    void longAppNameDoesNotBreakTheRest() {
        assertThat(save("first.example", values("app", "가".repeat(80), "name", "가짜이름", "phone", "01000001234")).stored()).isTrue();

        assertThat(identities.open(owner, null, "other.example").orElseThrow().values().fields()).containsExactlyInAnyOrder("name", "phone");
    }


    private static SimpleAuthPlan.Field carrierOf(String... options) {
        return new SimpleAuthPlan.Field("carrier", TARGET, List.of(options));
    }


    @Test
    @DisplayName("통신사 이름 없는 알뜰폰을 따로 고를 수 있는 화면이면 카드가 통신사를 저장한다고 알리고, 고른 통신사가 다음 사이트에도 쓰인다")
    void cardAndStorageAgreeOnCarrier() {
        String host = "cert.other.example";
        SimpleAuthPlan plan = plan(host, field("name"), carrierOf("SKT", "KT", "LG U+", "알뜰폰"));
        save("first.example", values("app", "가짜톡", "name", "가짜이름"));
        SimpleAuths auths = screen(host, plan);
        UUID card = UUID.randomUUID();
        auths.auto(browser(owner), card, "other.example", plan, STUCK, null);

        assertThat(auths.view(browser(owner), card, "other.example", plan).fields()).singleElement().satisfies(field -> {
            assertThat(field.saving()).isTrue();
            assertThat(field.onceOptions()).containsExactly("알뜰폰");
        });
        auths.submit(browser(owner), card, "other.example", plan, STUCK, values("carrier", "SKT"), null, null);
        auths.view(browser(owner), card, "other.example", plan);
        assertThat(identities.view(owner).saved()).contains(IdentityKind.CARRIER);
        auths.end(card, true);
        assertThat(auths.auto(browser(owner), UUID.randomUUID(), "third.example", plan, STUCK, null)).isEqualTo(SimpleAuthAuto.REQUESTED);
    }


    @Test
    @DisplayName("이번에만 쓰는 칸(알뜰폰을 구분하지 않는 화면의 통신사, 주민등록번호 뒷자리)만 물은 카드는 요청이 나가도 저장했다고 알리지 않고 기록도 늘리지 않는다")
    void doesNotSaySavedForOnceOnlyCard() {
        save("first.example", values("app", "가짜톡", "name", "가짜이름"));
        Map<SimpleAuthPlan.Field, String> once = Map.of(carrierOf("SKT", "KT", "LG U+"), "SKT", field("rrn_back"), RRN_BACK);

        once.forEach((asked, value) -> {
            String host = "cert.other.example";
            SimpleAuthPlan plan = plan(host, field("name"), asked);
            SimpleAuths auths = screen(host, plan);
            UUID card = UUID.randomUUID();
            auths.auto(browser(owner), card, "other.example", plan, STUCK, null);
            assertThat(auths.view(browser(owner), card, "other.example", plan).fields()).singleElement().satisfies(field -> assertThat(field.saving()).isFalse());

            auths.submit(browser(owner), card, "other.example", plan, STUCK, values(asked.kind(), value), null, null);

            assertThat(auths.view(browser(owner), card, "other.example", plan)).satisfies(done -> {
                assertThat(done.step()).isEqualTo(Step.APPROVAL);
                assertThat(done.notice()).isNull();
            });
            auths.end(card, true);
        });
        assertThat(replacedCount()).isZero();
    }


    /** 첫 요청은 정보 오류로 거절하고 그 뒤에는 지정한 결과를 돌려준다. */
    private SimpleAuths firstRequestRefused(String host, SimpleAuthPlan plan, SimpleAuthJudged retry) {
        AtomicInteger asked = new AtomicInteger();
        SimpleAuthJudge judge = mock(SimpleAuthJudge.class, call -> asked.getAndIncrement() == 0
            ? new SimpleAuthJudged(SimpleAuthJudged.Outcome.REFUSED, "정보가 맞지 않아요", false)
            : retry);
        return screen(host, plan, judge);
    }


    private SimpleAuths refusedOnce(String host, SimpleAuthPlan plan) {
        SimpleAuths auths = firstRequestRefused(host, plan, new SimpleAuthJudged(SimpleAuthJudged.Outcome.SENT, ""));
        assertThat(auths.auto(browser(owner), UUID.randomUUID(), "other.example", plan, STUCK, null)).isEqualTo(SimpleAuthAuto.REFUSED);
        assertThat(auths.auto(browser(owner), UUID.randomUUID(), "other.example", plan, STUCK, null)).as("거절된 값을 다시 보내지 않는다").isEqualTo(SimpleAuthAuto.NOT_SENT);
        return auths;
    }


    /** 카드로 모든 칸을 받아 요청이 나간 것까지 확인한다. */
    private void sendByCard(SimpleAuths auths, SimpleAuthPlan plan, SimpleAuthValues given) {
        UUID card = UUID.randomUUID();
        auths.view(browser(owner), card, "other.example", plan);
        auths.submit(browser(owner), card, "other.example", plan, STUCK, given, null, null);
        assertThat(auths.view(browser(owner), card, "other.example", plan).step()).isEqualTo(Step.APPROVAL);
        auths.end(card, true);
    }


    @Test
    @DisplayName("저장한 통신사가 없고 알뜰폰으로 거절된 뒤 번호를 고쳐 성공하면 다음 카드는 통신사만 묻는다")
    void asksOnlyForMissingCarrierAfterPhoneCorrection() {
        SimpleAuthPlan plan = phoneAndCarrierPlan();
        SimpleAuths auths = firstRequestRefused(plan.host(), plan, new SimpleAuthJudged(SimpleAuthJudged.Outcome.SENT, ""));
        rejectSavedPhone(auths, plan);
        sendByCard(auths, plan, values("app", "a0", "name", "가짜이름", "phone", "01000005678", "carrier", "알뜰폰"));

        assertThat(identities.view(owner).phoneLast4()).isEqualTo("5678");
        assertThat(identities.view(owner).saved()).doesNotContain(IdentityKind.CARRIER);
        assertOnlyCarrierAsked(auths, plan, UUID.randomUUID());
    }


    @Test
    @DisplayName("거절된 번호를 그대로 넣고 알뜰폰을 고른 뒤 화면이 만료되면 다음 카드에서도 번호를 다시 묻는다")
    void keepsRefusedPhoneBlockedWhenRetryExpires() {
        SimpleAuthPlan plan = phoneAndCarrierPlan();
        SimpleAuths auths = firstRequestRefused(plan.host(), plan, new SimpleAuthJudged(SimpleAuthJudged.Outcome.REFUSED, "화면이 만료됐어요", true));
        rejectSavedPhone(auths, plan);
        UUID retry = UUID.randomUUID();
        auths.view(browser(owner), retry, "other.example", plan);
        auths.submit(browser(owner), retry, "other.example", plan, STUCK,
            values("app", "a0", "name", "가짜이름", "phone", "01000001234", "carrier", "알뜰폰"), null, null);
        assertThat(auths.view(browser(owner), retry, "other.example", plan).step()).isEqualTo(Step.DONE);
        auths.end(retry, true);

        assertAllAsked(auths, plan);
    }


    @Test
    @DisplayName("거절됐던 번호를 그대로 다시 넣어 사이트가 받아들이면 다음에는 통신사만 묻는다")
    void reusesUnchangedPhoneAfterAcceptance() {
        SimpleAuthPlan plan = phoneAndCarrierPlan();
        SimpleAuths auths = firstRequestRefused(plan.host(), plan, new SimpleAuthJudged(SimpleAuthJudged.Outcome.SENT, ""));
        rejectSavedPhone(auths, plan);
        sendByCard(auths, plan, values("app", "a0", "name", "가짜이름", "phone", "01000001234", "carrier", "알뜰폰"));
        assertOnlyCarrierAsked(auths, plan, UUID.randomUUID());
    }


    @Test
    @DisplayName("정보 오류 없이 화면만 만료됐으면 저장한 번호를 차단하지 않는다")
    void doesNotBlockPhoneOnExpiryAlone() {
        SimpleAuthPlan plan = phoneAndCarrierPlan();
        SimpleAuths auths = screen(plan.host(), plan,
            mock(SimpleAuthJudge.class, call -> new SimpleAuthJudged(SimpleAuthJudged.Outcome.REFUSED, "화면이 만료됐어요", true)));
        submitCarrierAndExpectRefusal(auths, plan);
        assertOnlyCarrierAsked(auths, plan, UUID.randomUUID());
    }


    private static SimpleAuthPlan phoneAndCarrierPlan() {
        return plan("cert.other.example", field("name"), field("phone"), carrierOf("SKT", "KT", "LG U+", "알뜰폰"));
    }


    private void rejectSavedPhone(SimpleAuths auths, SimpleAuthPlan plan) {
        submitCarrierAndExpectRefusal(auths, plan);
        assertAllAsked(auths, plan);
    }


    private void submitCarrierAndExpectRefusal(SimpleAuths auths, SimpleAuthPlan plan) {
        save("first.example", values("app", "가짜톡", "name", "가짜이름", "phone", "01000001234"));
        UUID first = UUID.randomUUID();
        assertOnlyCarrierAsked(auths, plan, first);
        auths.submit(browser(owner), first, "other.example", plan, STUCK, values("carrier", "알뜰폰"), null, null);
        assertThat(auths.view(browser(owner), first, "other.example", plan).step()).isEqualTo(Step.DONE);
        auths.end(first, true);
    }


    private void assertAllAsked(SimpleAuths auths, SimpleAuthPlan plan) {
        UUID nextCard = UUID.randomUUID();
        assertThat(auths.auto(browser(owner), nextCard, "other.example", plan, STUCK, null)).isEqualTo(SimpleAuthAuto.NOT_SENT);
        SimpleAuthCardState next = auths.view(browser(owner), nextCard, "other.example", plan);
        assertThat(next.apps()).isNotEmpty();
        assertThat(next.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactlyInAnyOrder("name", "phone", "carrier");
    }


    private void assertOnlyCarrierAsked(SimpleAuths auths, SimpleAuthPlan plan, UUID card) {
        assertThat(auths.auto(browser(owner), card, "other.example", plan, STUCK, null)).isEqualTo(SimpleAuthAuto.NOT_SENT);
        SimpleAuthCardState asked = auths.view(browser(owner), card, "other.example", plan);
        assertThat(asked.apps()).isEmpty();
        assertThat(asked.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactly("carrier");
    }


    @Test
    @DisplayName("알뜰폰을 고른 카드가 늦게 저장돼도 프로필에서 새로 고른 통신사를 거절된 값으로 보지 않는다")
    void respectsNewerCarrierOnLateSave() {
        save("first.example", values("carrier", "SKT", "phone", "01000001234"));
        Instant received = clock.instant();
        assertThat(identities.save(owner, null, values("carrier", "KT"), EVERY, false, null).stored()).isTrue();

        assertThat(identities.save(owner, "other.example", values("phone", "01000005678"), EVERY, true, received)).isEqualTo(SaveOutcome.REPLACED);
        SimpleAuthPlan plan = plan("cert.other.example", carrierOf("SKT", "KT", "LG U+", "알뜰폰"));
        SimpleAuths auths = screen(plan.host(), plan);
        Map<String, String> filled = captureFilled(plan, plan.host());
        sendByCard(auths, plan, values("app", "a0"));
        assertThat(filled).containsEntry("carrier", "KT");
    }


    @Test
    @DisplayName("사이트가 저장한 통신사를 받지 않은 뒤 통신사를 저장하지 않는 화면에서 맞는 통신사로 성공해도, 다음 요청에 거절된 통신사를 다시 보내지 않는다")
    void doesNotResendRefusedCarrierThatWasNotReplaced() {
        String host = "cert.other.example";
        SimpleAuthPlan plan = plan(host, field("name"), carrierOf("SKT", "KT", "LG U+"));

        SimpleAuthPlan budget = plan(host, field("name"), carrierOf("SKT", "KT", "LG U+", "알뜰폰"));

        for (String name : List.of("가짜이름", "새가짜이름")) {
            for (Map.Entry<SimpleAuthPlan, String> screen : Map.of(plan, "KT", budget, "알뜰폰").entrySet()) {
                // 한 사이트의 한 시간 상한에 걸리지 않게 새 사용자로 한다
                setUp();
                identities.save(owner, null, values("app", "가짜톡", "name", "가짜이름", "carrier", "SKT"), EVERY, false, null);
                SimpleAuths auths = refusedOnce(host, screen.getKey());

                sendByCard(auths, screen.getKey(), values("app", "a0", "name", name, "carrier", screen.getValue()));

                SimpleAuthCardState next = auths.view(browser(owner), UUID.randomUUID(), "other.example", screen.getKey());
                assertThat(next.apps()).isNotEmpty();
                assertThat(next.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactlyInAnyOrder("name", "carrier");
                assertThat(auths.auto(browser(owner), UUID.randomUUID(), "other.example", screen.getKey(), STUCK, null)).as(name + " " + screen.getValue())
                    .isEqualTo(SimpleAuthAuto.NOT_SENT);
            }
        }
    }


    @Test
    @DisplayName("사이트가 저장한 본인 정보를 받지 않은 뒤 카드로 성공했거나 프로필에서 고쳤으면, 다음 요청은 묻지 않고 저장한 값으로 보낸다")
    void usesSavedIdentityAgainAfterItIsFixed() {
        String host = "cert.other.example";
        SimpleAuthPlan plan = plan(host, field("name"), field("phone"));
        save("first.example", values("app", "가짜톡", "name", "가짜이름", "phone", "01000001234"));

        SimpleAuths byCard = refusedOnce(host, plan);
        sendByCard(byCard, plan, values("app", "a1", "name", "가짜이름", "phone", "01000005678"));
        assertThat(byCard.auto(browser(owner), UUID.randomUUID(), "other.example", plan, STUCK, null)).as("카드로 성공").isEqualTo(SimpleAuthAuto.REQUESTED);

        // 한 사이트의 한 시간 상한에 걸리지 않게 새 사용자로 다시 한다
        setUp();
        save("first.example", values("app", "가짜톡", "name", "가짜이름", "phone", "01000001234"));
        SimpleAuths byProfile = refusedOnce(host, plan);
        assertThat(identities.save(owner, null, values("phone", "01000009999"), EVERY, false, null).stored()).isTrue();
        assertThat(byProfile.auto(browser(owner), UUID.randomUUID(), "other.example", plan, STUCK, null)).as("프로필에서 고침").isEqualTo(SimpleAuthAuto.REQUESTED);
    }


    private int replacedCount() {
        String history = jdbc.queryForObject("SELECT history FROM browser_saved_login WHERE user_id = ? AND kind = 'SIMPLE_AUTH'", String.class, owner);
        return history.split("REPLACED", -1).length - 1;
    }


    @Test
    @DisplayName("스위치를 끈 채 카드로 보낸 값은 요청이 나간 뒤 스위치를 켜도 저장하지 않고 저장했다고 알리지 않는다")
    void doesNotKeepValuesReceivedWhileDisabled() {
        SimpleAuthPlan plan = plan("cert.other.example", field("name"));
        SimpleAuths auths = screen("cert.other.example", plan);
        UUID card = UUID.randomUUID();
        identities.setEnabled(owner, false);
        assertThat(auths.submit(browser(owner), card, "other.example", plan, STUCK, values("app", "a0", "name", "가짜이름"), null, null).step()).isEqualTo(Step.APPROVAL);

        identities.setEnabled(owner, true);

        assertThat(auths.view(browser(owner), card, "other.example", plan)).satisfies(done -> {
            assertThat(done.step()).isEqualTo(Step.APPROVAL);
            assertThat(done.notice()).isNull();
        });
        assertThat(identities.view(owner).saved()).isEmpty();
    }


    @Test
    @DisplayName("카드는 스위치가 켜졌을 때만 넣은 값을 저장한다고 알린다")
    void cardTellsWhetherItSaves() {
        SimpleAuthPlan plan = plan("cert.other.example", field("name"));
        SimpleAuths auths = screen("cert.other.example", plan);

        assertThat(auths.view(browser(owner), UUID.randomUUID(), "other.example", plan).saving()).isTrue();
        identities.setEnabled(owner, false);
        assertThat(auths.view(browser(owner), UUID.randomUUID(), "other.example", plan).saving()).isFalse();
    }


    @Test
    @DisplayName("시도 상한은 사이트마다 따로 세어, 한 사이트가 상한에 닿아도 다른 사이트에는 쓸 수 있다")
    void limitsAttemptsPerSite() {
        save("first.example", full());

        assertThat(identities.reserveAttempt(owner, "first.example", 2)).isTrue();
        assertThat(identities.reserveAttempt(owner, "first.example", 2)).isTrue();
        assertThat(identities.reserveAttempt(owner, "first.example", 2)).isFalse();
        assertThat(identities.reserveAttempt(owner, "other.example", 2)).isTrue();
        assertThat(identities.target(owner, "first.example").orElseThrow().recentAttempts()).isEqualTo(2);
    }


    @Test
    @DisplayName("작업 기록을 남기지 못하면 값을 풀지 않는다. 꺼내기는 비고, 프로필에는 저장한 때만 보이며, 더하기는 하지 않는다")
    void doesNotOpenWithoutWorkLog() {
        save("first.example", full());
        SavedLoginWorkLogs broken = mock(SavedLoginWorkLogs.class);
        doThrow(new IllegalStateException("db")).when(broken).openingIdentity(any(), any(), any());
        SavedIdentities withoutLog = identities(broken);

        assertThat(withoutLog.open(owner, null, "other.example")).isEmpty();
        assertThat(withoutLog.save(owner, "other.example", values("name", "다른이름"), EVERY, false, clock.instant())).isEqualTo(SaveOutcome.UNAVAILABLE);
        assertThat(withoutLog.view(owner)).satisfies(view -> {
            assertThat(view.name()).isEmpty();
            assertThat(view.saved()).isEmpty();
            assertThat(view.savedAt()).isNotNull();
        });
        assertThat(identities.view(owner).name()).isEqualTo("가짜이름");
    }


    @Test
    @DisplayName("다른 사용자의 본인 정보는 꺼내지 못한다")
    void otherUserCannotOpen() {
        save("first.example", full());

        assertThat(identities.target(owner + 1_000_000, "first.example")).isEmpty();
        assertThat(identities.open(owner + 1_000_000, null, "first.example")).isEmpty();
    }


    @Test
    @DisplayName("프로필은 이름, 휴대폰 뒤 네 자리, 인증 앱과 저장된 칸의 종류만 보이고, 생년월일과 주민등록번호 뒷자리는 응답과 DB 원문에 없다")
    void showsOnlyVisibleFields() throws Exception {
        save("first.example", full());

        String body = mvc().perform(get(PATH))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.available").value(true))
            .andExpect(jsonPath("$.enabled").value(true))
            .andExpect(jsonPath("$.name").value("가짜이름"))
            .andExpect(jsonPath("$.phoneLast4").value("1234"))
            .andExpect(jsonPath("$.app").value("가짜톡"))
            .andExpect(jsonPath("$.saved.length()").value(6))
            .andExpect(matchesContract("platform"))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain(BIRTH, RRN_BACK, "0100000");
        assertThat(sealed()).singleElement().asString().isNotBlank().doesNotContain(BIRTH, RRN_BACK, "가짜이름", "01000001234");
        assertThat(savedLogins.list(owner).items()).isEmpty();
    }


    @Test
    @DisplayName("프로필에서 온 칸만 고치고, 틀린 칸이 섞이면 아무것도 바꾸지 않으며, 스위치가 꺼져 있어도 고친다")
    void editsGivenFieldsOnly() throws Exception {
        MockMvc mvc = mvc();
        edit(mvc, "{\"name\":\"가짜이름\",\"phone\":\"010-0000-1234\",\"birth\":\"1999-01-02\",\"carrier\":\"LGU_MVNO\"}").andExpect(status().isOk())
            .andExpect(jsonPath("$.phoneLast4").value("1234")).andExpect(jsonPath("$.saved.length()").value(4)).andExpect(matchesContract("platform"));
        mvc.perform(put(PATH + "/enabled").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}")).andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.name").value("가짜이름"));

        edit(mvc, "{\"phone\":\"01000005678\"}").andExpect(status().isOk()).andExpect(jsonPath("$.name").value("가짜이름"))
            .andExpect(jsonPath("$.phoneLast4").value("5678")).andExpect(jsonPath("$.enabled").value(false));

        for (String bad : List.of("{\"name\":\"다른이름\",\"phone\":\"12\"}", "{\"rrn_back\":\"0000000\"}", "{\"birth\":\"990102\"}", "{}", "[]")) {
            edit(mvc, bad).andExpect(status().isBadRequest());
        }
        mvc.perform(get(PATH)).andExpect(jsonPath("$.name").value("가짜이름")).andExpect(jsonPath("$.phoneLast4").value("5678"));
    }


    private String openedGender() {
        return identities.open(owner, null, "first.example").orElseThrow().values().get("gender").map(value -> new String(value, StandardCharsets.UTF_8)).orElse("");
    }


    @Test
    @DisplayName("프로필에서 고른 성별은 저장됐다는 것만 보이고 다시 꺼내면 고른 값이며, 다른 칸만 고치면 남고, 지우면 사라진다")
    void savesGender() throws Exception {
        MockMvc mvc = mvc();
        String body = edit(mvc, "{\"gender\":\"FEMALE\",\"gender_digit\":\"1\"}").andExpect(status().isOk()).andExpect(matchesContract("platform"))
            .andExpect(jsonPath("$.saved.length()").value(2)).andExpect(jsonPath("$.saved[0]").value("GENDER"))
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).doesNotContain("FEMALE");
        assertThat(sealed()).singleElement().asString().isNotBlank().doesNotContain("FEMALE");
        assertThat(openedGender()).as("성별 숫자와 어긋나도 고른 그대로다").isEqualTo("FEMALE");

        edit(mvc, "{\"name\":\"가짜이름\"}").andExpect(status().isOk());
        assertThat(openedGender()).isEqualTo("FEMALE");
        edit(mvc, "{\"gender\":\"MALE\"}").andExpect(status().isOk());
        assertThat(openedGender()).isEqualTo("MALE");
        assertThat(summaries()).noneMatch(summary -> summary.contains("MALE"));

        mvc.perform(delete(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$.saved.length()").value(0));
        assertThat(sealed()).containsOnlyNulls();
    }


    @Test
    @DisplayName("성별을 비워 두면 성별 숫자가 있어도 짐작해 채우지 않고, 모르는 성별은 거절하며 답에 그 값을 넣지 않는다")
    void leavesGenderEmpty() throws Exception {
        MockMvc mvc = mvc();
        edit(mvc, "{\"gender_digit\":\"1\"}").andExpect(status().isOk());
        assertThat(openedGender()).isEmpty();

        for (String bad : List.of("여자사람", "")) {
            String refused = edit(mvc, "{\"gender\":\"" + bad + "\"}").andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(refused).doesNotContain("여자사람");
        }
        assertThat(openedGender()).isEmpty();
    }


    @Test
    @DisplayName("한 사용자가 저장한 성별은 다른 사용자의 프로필에 보이지 않고 꺼내지지 않는다")
    void hidesGenderFromOtherUser() throws Exception {
        edit(mvc(), "{\"gender\":\"FEMALE\"}").andExpect(status().isOk());
        Long other = owner + 1_000_000;

        CurrentUser user = new CurrentUser(other, "other@example.com", "other@example.com", 1L, UserRole.MEMBER);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));

        mvc().perform(get(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$.saved.length()").value(0));
        assertThat(identities.open(other, null, "first.example")).isEmpty();
    }


    private static ResultActions edit(MockMvc mvc, String body) throws Exception {
        return mvc.perform(patch(PATH).contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8)));
    }


    @Test
    @DisplayName("프로필에서 지우면 값이 모두 사라지고 스위치는 남으며, 저장한 것이 없어도 200 이다")
    void deletesFromProfile() throws Exception {
        save("first.example", full());
        identities.setEnabled(owner, false);
        MockMvc mvc = mvc();

        for (int i = 0; i < 2; i++) {
            mvc.perform(delete(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$.saved.length()").value(0))
                .andExpect(jsonPath("$.name").value("")).andExpect(jsonPath("$.enabled").value(false)).andExpect(matchesContract("platform"));
        }
        assertThat(sealed()).containsOnlyNulls();
    }


    @Test
    @DisplayName("여러 사이트에서 저장해도 사용자마다 한 줄이고, 마지막에 쓴 앱으로 바뀐다")
    void keepsOneRowPerUser() {
        save("first.example", full());
        assertThat(save("other.example", values("app", "가짜패스"))).isEqualTo(SaveOutcome.REPLACED);

        assertThat(sealed()).hasSize(1);
        assertThat(identities.view(owner)).satisfies(view -> {
            assertThat(view.app()).isEqualTo("가짜패스");
            assertThat(view.name()).isEqualTo("가짜이름");
        });
    }


    private List<String> sealed() {
        return jdbc.queryForList("SELECT identity_sealed FROM browser_saved_login WHERE user_id = ? AND kind = 'SIMPLE_AUTH'", String.class, owner);
    }


    private List<String> summaries() {
        return jdbc.queryForList("SELECT summary FROM work_log WHERE user_id = ?", String.class, owner);
    }
}
