package com.bifos.assistant.browser.simpleauth.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;

import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityOpened;
import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityTarget;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.domain.type.SimpleAuthWatch;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthAuto;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthUnconfirmed;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState.Step;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.ApiException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.function.Function;
import java.util.concurrent.ConcurrentHashMap;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

/**
 * 간편인증 카드의 진행 기록을 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」 의 끝 표, 「PR8 본인 정보 저장」). 화면
 * 일과 저장은 대역이다. 값은 모두 지어낸 것이다.
 */
@DisplayName("간편인증 카드의 진행 기록")
class SimpleAuthsTest {

    private static final Long OWNER = 7L;
    private static final String SITE = "example.com";
    private static final String HOST = "auth.example.com";
    private static final String STUCK = "STUCK1";
    private static final String AUTH = "AUTH1";
    private static final String SECRET_BACK = "fake-rrn-back-0000000";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserLoginDriver driver = mock(BrowserLoginDriver.class);
    private final SimpleAuthScreens screens = mock(SimpleAuthScreens.class);
    private final SavedIdentities identities = mock(SavedIdentities.class);
    private final SavedLoginWorkLogs workLogs = mock(SavedLoginWorkLogs.class);
    private final BrowserHumanHold humans = mock(BrowserHumanHold.class);
    private final AtomicInteger released = new AtomicInteger();
    private Instant now = Instant.parse("2026-12-10T00:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }


        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }


        @Override
        public Instant instant() {
            return now;
        }
    };
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final SimpleAuths auths = new SimpleAuths(driver, screens, identities, workLogs, humans, clock, events);
    private final UUID key = UUID.randomUUID();
    private final SimpleAuthPlan plan = new SimpleAuthPlan(HOST,
        List.of(new SimpleAuthPlan.Target("sig-app-1", "가짜톡"), new SimpleAuthPlan.Target("sig-app-2", "가짜패스")),
        List.of(new SimpleAuthPlan.Field("name", new SimpleAuthPlan.Target("sig-name", "이름"), List.of()),
            new SimpleAuthPlan.Field("rrn_back", new SimpleAuthPlan.Target("sig-rrn", "주민등록번호 뒷자리"), List.of()),
            new SimpleAuthPlan.Field("carrier", new SimpleAuthPlan.Target("sig-carrier", "통신사"), List.of("가짜통신", "다른통신"))),
        new SimpleAuthPlan.Target("sig-submit", "인증 요청"), null);


    @BeforeEach
    void setUp() {
        when(driver.open(browser(OWNER), STUCK)).thenAnswer(call -> Optional.of(new LoginTab(AUTH, HOST, released::incrementAndGet, "https://" + HOST + "/simple", STUCK)));
        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any()))
            .thenReturn(Optional.of(new SimpleAuthRequested(1001, "https://" + HOST + "/simple", "F1", false)));
        when(screens.watch(eq(browser(OWNER)), any(), eq(plan), any())).thenReturn(SimpleAuthWatch.WAITING);
        when(screens.clearAndClose(eq(browser(OWNER)), any())).thenReturn(true);
        when(identities.target(OWNER, SITE)).thenReturn(Optional.empty());
        when(identities.reserveAttempt(OWNER, SITE, BrowserRelogin.MAX_ATTEMPTS)).thenReturn(true);
        when(identities.save(eq(OWNER), eq(SITE), eq(HOST), any())).thenReturn(SaveOutcome.SAVED);
    }


    private static SimpleAuthValues values(String... pairs) {
        Map<String, byte[]> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put(pairs[i], pairs[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return new SimpleAuthValues(values);
    }


    private static SimpleAuthValues full() {
        return values("app", "a1", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "가짜통신");
    }


    private SimpleAuthCardState submit(SimpleAuthValues values) {
        return auths.submit(browser(OWNER), key, SITE, plan, STUCK, values, null);
    }


    private SimpleAuthCardState view() {
        return auths.view(browser(OWNER), key, SITE, plan);
    }


    @Test
    @DisplayName("저장값 없이 일부 칸만 받으면 받은 값을 보관하지 않고 모든 칸과 앱을 다시 물어 다음 제출이 빠짐없이 오게 한다")
    void asksEverythingAgainAfterPartialSubmit() {
        SimpleAuthCardState state = submit(values("app", "a1", "name", "가짜이름"));
        Instant submitted = now;
        now = now.plusSeconds(2);

        assertThat(state.step()).isEqualTo(Step.FORM);
        assertThat(state.apps()).extracting(SimpleAuthCardState.App::id).containsExactly("a0", "a1");
        assertThat(state.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactly("name", "rrn_back", "carrier");
        assertThat(view().step()).isEqualTo(Step.FORM);
        assertThat(auths.humanActivityAt(browser(OWNER), key)).contains(submitted);
        verify(driver, never()).open(any(), any());
    }


    @Test
    @DisplayName("처음 읽은 카드는 화면이 묻는 칸과 앱을 모두 보이고 주민등록번호 뒷자리만 가린다")
    void showsFormWithEveryFieldAndApp() {
        SimpleAuthCardState state = view();

        assertThat(state.step()).isEqualTo(Step.FORM);
        assertThat(state.apps()).extracting(SimpleAuthCardState.App::id).containsExactly("a0", "a1");
        assertThat(state.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactly("name", "rrn_back", "carrier");
        assertThat(state.fields()).filteredOn(SimpleAuthCardState.Field::secret).extracting(SimpleAuthCardState.Field::kind).containsExactly("rrn_back");
        assertThat(state.saved()).isFalse();
    }


    @Test
    @DisplayName("값을 받으면 고른 앱의 화면 이름으로 요청하고 승인 기다림이 되며, 응답에 값이 없다")
    void requestsAndWaitsForApproval() {
        SimpleAuthCardState state = submit(full());

        assertThat(state.step()).isEqualTo(Step.APPROVAL);
        assertThat(state.app()).isEqualTo("가짜패스");
        verify(screens).request(eq(browser(OWNER)), any(), eq(plan), eq("가짜패스"), any());
        assertThat(JSON.writeValueAsString(state)).doesNotContain(SECRET_BACK, "가짜이름");
        assertThat(released.get()).isZero();
    }


    @Test
    @DisplayName("끝 판정이면 본인 정보를 저장하고 인증 탭을 닫지 않은 채 잠금만 놓는다")
    void savesAndKeepsTabWhenDone() {
        submit(full());
        when(screens.watch(eq(browser(OWNER)), any(), eq(plan), any())).thenReturn(SimpleAuthWatch.DONE);

        SimpleAuthCardState state = view();

        assertThat(state.step()).isEqualTo(Step.DONE);
        assertThat(state.notice()).isEqualTo("saved");
        ArgumentCaptor<SimpleAuthValues> saved = ArgumentCaptor.forClass(SimpleAuthValues.class);
        verify(identities).save(eq(OWNER), eq(SITE), eq(HOST), saved.capture());
        assertThat(saved.getValue().fields()).containsExactlyInAnyOrder("app", "name", "rrn_back", "carrier");
        assertThat(new String(saved.getValue().get("app").orElseThrow(), StandardCharsets.UTF_8)).isEqualTo("가짜패스");
        verify(screens, never()).clearAndClose(any(), any());
        assertThat(released.get()).isEqualTo(1);
        assertThat(JSON.writeValueAsString(state)).doesNotContain(SECRET_BACK);
    }


    @Test
    @DisplayName("승인 기다림이 5분을 넘으면 칸을 비우고 인증 탭을 닫은 뒤 승인을 받지 못했다고 알린다")
    void expiresAfterFiveMinutes() {
        submit(full());
        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);

        SimpleAuthCardState state = view();

        assertThat(state.step()).isEqualTo(Step.EXPIRED);
        assertThat(state.notice()).isEqualTo("expired");
        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        verify(identities, never()).save(any(), any(), any(), any());
        assertThat(released.get()).isEqualTo(1);
    }


    /** 요청의 응답을 잃어 갔는지 모르는 카드를 만든다. */
    private void submitUnsure() {
        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any()))
            .thenReturn(Optional.of(new SimpleAuthRequested(1001, "https://" + HOST + "/simple", "F1", true)));
        assertThat(submit(full()).step()).isEqualTo(Step.APPROVAL);
    }


    @Test
    @DisplayName("응답을 잃은 요청 뒤 화면이 넘어가면 다시 누르지 않고, 마쳤다고 하거나 본인 정보를 저장하지 않은 채 탭을 남겨 비서가 읽게 한다")
    void leavesUnsureScreenToTheAssistant() {
        submitUnsure();
        when(screens.watch(eq(browser(OWNER)), any(), eq(plan), any())).thenReturn(SimpleAuthWatch.UNREAD, SimpleAuthWatch.WAITING, SimpleAuthWatch.DONE);

        assertThat(view().step()).as("서비스가 아직 답하지 않음").isEqualTo(Step.APPROVAL);
        assertThat(submit(full()).step()).as("카드를 다시 눌러도 기다린다").isEqualTo(Step.APPROVAL);
        assertThat(view().notice()).as("요청했다고 하지 않는다").isEqualTo("unsure");
        SimpleAuthCardState moved = view();
        assertThat(moved.step()).isEqualTo(Step.DONE);
        assertThat(moved.notice()).isEqualTo("unsure");

        verify(identities, never()).save(any(), any(), any(), any());
        verify(screens, never()).clearAndClose(any(), any());
        assertThat(released.get()).as("비서가 읽게 잠금을 놓는다").isEqualTo(1);
        verify(screens).request(any(), any(), any(), any(), any());
        verify(events, never()).publishEvent(any(Object.class));
    }


    @Test
    @DisplayName("응답을 잃은 요청이 갔는지 5분이 지나도 모르면 다시 누르지 않고 인증 탭을 닫은 뒤 한 번만 알린다")
    void tellsWhenUnsureToTheEnd() {
        submitUnsure();
        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);

        assertThat(view().step()).isEqualTo(Step.EXPIRED);
        auths.expire();
        assertThat(view().notice()).as("승인을 받지 못했다고 하지 않는다").isEqualTo("unsure");

        verify(events).publishEvent(new SimpleAuthUnconfirmed(key));
        verify(screens).request(any(), any(), any(), any(), any());
        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        assertThat(released.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("갔는지 모른 채 끝난 카드는 10분이 지나도 빈 입력으로 돌아가지 않고 휴대폰 안내를 닫힐 때까지 보인다")
    void keepsUnsureCardUntilClosed() {
        submitUnsure();
        now = now.plus(Duration.ofMinutes(6));
        auths.expire();
        now = now.plus(Duration.ofHours(1));
        auths.expire();

        assertThat(view().step()).isEqualTo(Step.EXPIRED);
        assertThat(view().notice()).isEqualTo("unsure");
        assertThat(submit(full()).step()).as("다시 요청하지 않는다").isEqualTo(Step.EXPIRED);
        verify(screens).request(any(), any(), any(), any(), any());

        auths.end(key, false);
        assertThat(auths.known(OWNER, key)).as("닫히면 뺀다").isEmpty();
    }


    @Test
    @DisplayName("승인을 받지 못한 것이 확실한 카드의 기록은 지금처럼 10분 뒤에 뺀다")
    void removesKnownResultAfterLifetime() {
        submit(full());
        now = now.plus(Duration.ofMinutes(6));
        auths.expire();
        assertThat(auths.known(OWNER, key).orElseThrow().step()).isEqualTo(Step.EXPIRED);
        assertThat(auths.known(8L, key)).as("다른 사용자").isEmpty();
        now = now.plus(Duration.ofMinutes(5));
        auths.expire();

        assertThat(auths.known(OWNER, key)).isEmpty();
    }


    @Test
    @DisplayName("보내지 못한 요청과 보낸 것이 확실한 요청이 끝날 때는 휴대폰을 확인하라고 알리지 않는다")
    void doesNotTellWhenResultIsKnown() {
        submit(full());
        when(screens.watch(eq(browser(OWNER)), any(), eq(plan), any())).thenReturn(SimpleAuthWatch.UNREAD);
        assertThat(view().step()).as("보낸 뒤 탭을 읽지 못함").isEqualTo(Step.EXPIRED);

        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any())).thenReturn(Optional.empty());
        assertThat(auths.submit(browser(OWNER), UUID.randomUUID(), SITE, plan, STUCK, full(), null).step()).as("보내지 못함").isEqualTo(Step.SCREEN);

        verify(events, never()).publishEvent(any(Object.class));
    }


    @Test
    @DisplayName("갔는지 모르는 카드를 사람이 스스로 닫으면 인증 탭만 정리하고 따로 알리지 않는다")
    void doesNotTellWhenPersonClosesUnsureCard() {
        submitUnsure();

        auths.end(key, false);

        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        verify(events, never()).publishEvent(any(Object.class));
    }


    @Test
    @DisplayName("갔는지 모르는 요청은 카드를 닫아도 보낸 때부터 30분 동안 그 사용자와 그 사이트에서만 기억한다")
    void remembersUnsureRequestPerUserAndSite() {
        Instant sentAt = now;
        submitUnsure();
        auths.end(key, false);

        assertThat(auths.unconfirmedAt(OWNER, SITE)).as("카드를 닫은 뒤").contains(sentAt);
        assertThat(auths.unconfirmedAt(OWNER, "other.example")).as("다른 사이트").isEmpty();
        assertThat(auths.unconfirmedAt(8L, SITE)).as("다른 사용자").isEmpty();

        now = sentAt.plus(Duration.ofMinutes(30)).minusSeconds(1);
        auths.expire();
        assertThat(auths.unconfirmedAt(OWNER, SITE)).as("30분 직전").contains(sentAt);
        now = sentAt.plus(Duration.ofMinutes(30));
        assertThat(auths.unconfirmedAt(OWNER, SITE)).as("30분").isEmpty();
    }


    @Test
    @DisplayName("다시 보낸 요청이 간 것이 확실하면 앞 요청의 기억을 지우고, 보내지 못했으면 남긴다")
    void forgetsUnsureRequestOnceSentAgain() {
        submitUnsure();
        auths.end(key, false);

        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any())).thenReturn(Optional.empty());
        assertThat(auths.submit(browser(OWNER), UUID.randomUUID(), SITE, plan, STUCK, full(), null).step()).isEqualTo(Step.SCREEN);
        assertThat(auths.unconfirmedAt(OWNER, SITE)).as("보내지 못함").isPresent();

        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any()))
            .thenReturn(Optional.of(new SimpleAuthRequested(1002, "https://" + HOST + "/simple", "F1", false)));
        assertThat(auths.submit(browser(OWNER), UUID.randomUUID(), SITE, plan, STUCK, full(), null).step()).isEqualTo(Step.APPROVAL);
        assertThat(auths.unconfirmedAt(OWNER, SITE)).as("보냄").isEmpty();
    }


    @Test
    @DisplayName("승인을 기다리는 카드는 다른 실행에서도 그 사용자와 사이트로 찾고, 5분이 지나거나 끝나면 찾지 않는다")
    void findsCardAwaitingApproval() {
        assertThat(auths.awaiting(OWNER, SITE)).as("요청 전").isEmpty();
        submitUnsure();

        assertThat(auths.awaiting(OWNER, SITE).orElseThrow().notice()).isEqualTo("unsure");
        assertThat(auths.awaiting(OWNER, "other.example")).as("다른 사이트").isEmpty();
        assertThat(auths.awaiting(8L, SITE)).as("다른 사용자").isEmpty();

        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);
        assertThat(auths.awaiting(OWNER, SITE)).as("점검이 아직 끝내지 않은 카드").isEmpty();
        assertThat(auths.endedUnconfirmed(OWNER, key)).as("아직 끝나지 않음").isFalse();
        auths.expire();
        assertThat(auths.awaiting(OWNER, SITE)).as("끝난 카드").isEmpty();
        assertThat(auths.endedUnconfirmed(OWNER, key)).isTrue();
        assertThat(auths.endedUnconfirmed(8L, key)).as("다른 사용자").isFalse();
    }


    @Test
    @DisplayName("갔는지 모르는 요청 뒤 화면이 넘어가면 오류 화면일 수 있어 기억을 남기고, 끝났는지는 비서가 화면을 보고 정하게 한다")
    void keepsUnsureMemoryWhenScreenMoves() {
        submitUnsure();
        when(screens.watch(eq(browser(OWNER)), any(), eq(plan), any())).thenReturn(SimpleAuthWatch.DONE);

        assertThat(view().step()).isEqualTo(Step.DONE);

        assertThat(auths.unconfirmedAt(OWNER, SITE)).isPresent();
        assertThat(auths.awaiting(OWNER, SITE)).as("다음 인증을 막지 않는다").isEmpty();
    }


    @Test
    @DisplayName("모른 채 끝난 카드의 인증 탭을 닫지 못했으면 차례를 놓지 않고, 다음 점검에서 닫은 뒤에 놓고 알린다")
    void keepsTurnUntilAuthTabCloses() {
        when(screens.clearAndClose(eq(browser(OWNER)), any())).thenReturn(false, false, true);
        submitUnsure();
        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);

        auths.expire();
        assertThat(view().step()).as("카드는 끝난 안내를 보인다").isEqualTo(Step.EXPIRED);
        assertThat(auths.endedUnconfirmed(OWNER, key)).as("첫 닫기 실패").isFalse();
        auths.expire();
        assertThat(auths.endedUnconfirmed(OWNER, key)).as("다시 닫기 실패").isFalse();
        verify(events, never()).publishEvent(new BrowserOwnerChanged(OWNER));

        auths.expire();
        assertThat(auths.endedUnconfirmed(OWNER, key)).as("닫힘").isTrue();
        verify(events).publishEvent(new BrowserOwnerChanged(OWNER));
        auths.expire();
        verify(screens, times(3)).clearAndClose(eq(browser(OWNER)), any());
        verify(events).publishEvent(new SimpleAuthUnconfirmed(key));
    }


    @Test
    @DisplayName("닫지 못한 인증 탭은 10분 안에 카드를 닫으면 칸을 비우고 닫기를 한 번 더 한다")
    void closesAuthTabAgainWhenCardClosesWithinLifetime() {
        when(screens.clearAndClose(eq(browser(OWNER)), any())).thenReturn(false);
        submitUnsure();
        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);
        auths.expire();
        verify(screens).clearAndClose(eq(browser(OWNER)), any());

        auths.end(key, false);

        verify(screens, times(2)).clearAndClose(eq(browser(OWNER)), any());
    }


    @Test
    @DisplayName("인증 탭을 닫지 못한 채 카드가 차례를 쥘 수 있는 10분이 지나면, 다음 일이 그 탭을 쓸 수 있어 점검 때도 카드를 닫을 때도 칸을 비우거나 닫지 않는다")
    void stopsClosingAuthTabAfterLifetime() {
        when(screens.clearAndClose(eq(browser(OWNER)), any())).thenReturn(false);
        submitUnsure();
        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);
        auths.expire();
        now = now.plus(Duration.ofMinutes(5));
        auths.expire();
        auths.end(key, false);

        verify(screens).clearAndClose(eq(browser(OWNER)), any());
    }


    @Test
    @DisplayName("승인을 받지 못한 것이 확실한 카드는 모른 채 끝난 카드로 보지 않는다")
    void knownExpiryIsNotUnconfirmed() {
        submit(full());
        now = now.plus(Duration.ofMinutes(6));
        auths.expire();

        assertThat(auths.endedUnconfirmed(OWNER, key)).isFalse();
        assertThat(auths.unconfirmedAt(OWNER, SITE)).isEmpty();
    }


    @Test
    @DisplayName("저장한 본인 정보로 요청하다 응답을 잃으면 모른다고 돌려주고, 화면이 넘어가도 작업 기록을 성공으로 적지 않는다")
    void autoReturnsUnsure() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(HOST, 0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "가짜통신"), 55L)));
        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any()))
            .thenReturn(Optional.of(new SimpleAuthRequested(1001, "https://" + HOST + "/simple", "F1", true)));

        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.UNSURE);

        when(screens.watch(eq(browser(OWNER)), any(), eq(plan), any())).thenReturn(SimpleAuthWatch.DONE);
        view();
        verify(workLogs).finished(55L, WorkLogResult.UNKNOWN);
        verify(identities, never()).record(OWNER, SITE, SavedLoginEvent.USED, null);
    }


    @Test
    @DisplayName("승인을 기다리는 중 사람이 브라우저를 가져가면 바로 칸을 비우고 인증 탭을 닫고 잠금을 놓는다")
    void takeOverEndsApprovalWait() {
        submit(full());
        when(humans.held(OWNER)).thenReturn(true);

        auths.onOwnerChanged(new BrowserOwnerChanged(OWNER));

        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        verify(identities, never()).save(any(), any(), any(), any());
        assertThat(released.get()).isEqualTo(1);
        assertThat(view().step()).isEqualTo(Step.EXPIRED);
    }


    @Test
    @DisplayName("사람이 가져가지 않은 주인 변경 알림에는 승인 기다림을 그대로 둔다")
    void ownerChangeWithoutHumanKeepsWaiting() {
        submit(full());

        auths.onOwnerChanged(new BrowserOwnerChanged(OWNER));

        verify(screens, never()).clearAndClose(any(), any());
        assertThat(view().step()).isEqualTo(Step.APPROVAL);
    }


    @Test
    @DisplayName("가져오기 알림을 놓쳤어도 카드가 다시 읽을 때 사람이 쥐고 있으면 승인 기다림을 끝낸다")
    void viewEndsApprovalWaitWhenHumanHolds() {
        submit(full());
        when(humans.held(OWNER)).thenReturn(true);

        assertThat(view().step()).isEqualTo(Step.EXPIRED);
        verify(screens).clearAndClose(eq(browser(OWNER)), any());
    }


    @Test
    @DisplayName("점검이 5분을 넘긴 승인 기다림을 끝낸다")
    void sweepExpiresLongApproval() {
        submit(full());
        now = now.plus(Duration.ofMinutes(6));

        auths.expire();

        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        assertThat(released.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("잠금을 얻는 사이 주기 정리가 진행 기록을 뺐으면 그 기록으로 인증 탭을 열지 않고 다시 보내라고 답한다")
    @SuppressWarnings({"unchecked", "rawtypes"})
    void doesNotRequestOnRemovedEntry() {
        // 기록을 받은 직후 정리가 그 기록을 뺀 경합을 흉내 낸다
        Map racing = new ConcurrentHashMap() {

            @Override
            public Object computeIfAbsent(Object mapKey, Function mapping) {
                Object entry = super.computeIfAbsent(mapKey, mapping);
                remove(mapKey);
                return entry;
            }
        };
        ReflectionTestUtils.setField(auths, "entries", racing);

        assertThatThrownBy(() -> submit(full())).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));

        verify(driver, never()).open(any(), any());
    }


    @Test
    @DisplayName("승인을 기다리던 카드가 닫히면 칸을 비우고 인증 탭을 닫고, 그 뒤의 요청은 인증 탭을 다시 열지 않는다")
    void closesTabWhenCardCloses() {
        submit(full());

        auths.end(key, false);

        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        assertThat(released.get()).isEqualTo(1);
        assertThatThrownBy(() -> submit(full())).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        verify(driver).open(browser(OWNER), STUCK);
    }


    @Test
    @DisplayName("사람이 끝냈다고 닫을 때 끝 판정이면 저장하고 인증 탭을 남긴다")
    void savesWhenClosedAsDoneAndScreenIsDone() {
        submit(full());
        when(screens.watch(eq(browser(OWNER)), any(), eq(plan), any())).thenReturn(SimpleAuthWatch.DONE);

        auths.end(key, true);

        verify(identities).save(eq(OWNER), eq(SITE), eq(HOST), any());
        verify(screens, never()).clearAndClose(any(), any());
    }


    @Test
    @DisplayName("새 문서에서 넣지 못했으면 인증 탭을 비우고 닫은 뒤 멈춘 탭의 원격 화면으로 넘긴다")
    void fallsBackToRemoteScreen() {
        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any())).thenReturn(Optional.empty());

        SimpleAuthCardState state = submit(full());

        assertThat(state.step()).isEqualTo(Step.SCREEN);
        assertThat(state.tab()).isEqualTo(STUCK);
        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        assertThat(released.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("새로 연 문서가 판정 때와 다른 호스트면 값을 넣지 않고 닫는다")
    void doesNotFillTabOfOtherHost() {
        when(driver.open(browser(OWNER), STUCK)).thenReturn(Optional.of(new LoginTab(AUTH, "other.example.com", released::incrementAndGet, "https://x", STUCK)));

        SimpleAuthCardState state = submit(full());

        assertThat(state.step()).isEqualTo(Step.SCREEN);
        verify(screens, never()).request(any(), any(), any(), any(), any());
        verify(driver).close(eq(browser(OWNER)), eq(AUTH), any());
        assertThat(released.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("고를 칸의 값이 화면 선택지에 없으면 거절하고 인증 탭을 열지 않는다")
    void rejectsUnknownOption() {
        assertThatThrownBy(() -> submit(values("app", "a0", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "없는통신")))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(driver, never()).open(any(), any());
    }


    @Test
    @DisplayName("저장한 본인 정보가 있으면 빈 요청만으로 저장값과 저장한 앱으로 요청하고, 끝나면 쓴 기록을 남긴다")
    void fillsFromSavedIdentity() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(HOST, 0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "가짜통신", "phone", "01000001234"), 55L)));

        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.REQUESTED);

        ArgumentCaptor<SimpleAuthValues> filled = ArgumentCaptor.forClass(SimpleAuthValues.class);
        verify(screens).request(eq(browser(OWNER)), any(), eq(plan), eq("가짜톡"), filled.capture());
        verify(identities).reserveAttempt(OWNER, SITE, 3);
        assertThat(view().step()).isEqualTo(Step.APPROVAL);
        assertThat(view().saved()).isTrue();

        when(screens.watch(eq(browser(OWNER)), any(), eq(plan), any())).thenReturn(SimpleAuthWatch.DONE);
        assertThat(view().step()).isEqualTo(Step.DONE);
        verify(identities).record(OWNER, SITE, SavedLoginEvent.USED, null);
        verify(identities, never()).save(any(), any(), any(), any());
    }


    @Test
    @DisplayName("저장값을 쓴 요청이 끝날 때 사용 기록 저장이 실패해도 잠금을 놓고, 만료면 인증 탭도 닫는다")
    void releasesEvenWhenEndRecordFails() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(HOST, 0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "가짜통신"), 55L)));
        doThrow(new IllegalStateException("db")).when(identities).record(any(), any(), any(), any());
        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.REQUESTED);

        when(screens.watch(eq(browser(OWNER)), any(), eq(plan), any())).thenReturn(SimpleAuthWatch.GONE);

        assertThat(view().step()).isEqualTo(Step.EXPIRED);
        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        assertThat(released.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("자동으로 간편인증을 요청한 뒤 카드가 승인 상태를 조회해도 사람 활동 시각은 생기지 않는다")
    void automaticRequestAndPollingDoNotRecordHumanActivity() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(HOST, 0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "가짜통신"), 55L)));

        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.REQUESTED);
        assertThat(view().step()).isEqualTo(Step.APPROVAL);

        assertThat(auths.humanActivityAt(browser(OWNER), key)).isEmpty();
    }


    @Test
    @DisplayName("저장한 줄의 로그인 호스트가 이 화면과 다르면 저장값을 꺼내지 않는다")
    void doesNotUseIdentityOfOtherHost() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget("login.example.com", 0)));

        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.NOT_SENT);
        SimpleAuthCardState state = submit(values());

        assertThat(state.step()).isEqualTo(Step.FORM);
        verify(identities, never()).open(any(), any(), any());
        verify(driver, never()).open(any(), any());
    }


    @Test
    @DisplayName("저장한 줄이 없는 사이트는 저장값 없이 빈 카드다")
    void showsEmptyCardForSiteWithoutIdentity() {
        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.NOT_SENT);

        assertThat(view().saved()).isFalse();
        verify(identities, never()).open(any(), any(), any());
        verify(driver, never()).open(any(), any());
    }


    @Test
    @DisplayName("저장값에 없는 칸이 있으면 그 칸만 다시 묻고 인증 탭을 열지 않는다")
    void asksOnlyMissingFields() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(HOST, 0)));
        when(identities.open(OWNER, null, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(values("app", "가짜톡", "name", "가짜이름"), 55L)));

        SimpleAuthCardState state = submit(values());

        assertThat(state.step()).isEqualTo(Step.FORM);
        assertThat(state.saved()).isTrue();
        assertThat(state.apps()).isEmpty();
        assertThat(state.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactly("rrn_back", "carrier");
        verify(driver, never()).open(any(), any());
    }


    @Test
    @DisplayName("저장값을 꺼낸 뒤 카드가 선택지에 없는 값을 보내 거절되면 꺼낼 때 연 작업 기록을 실패로 끝낸다")
    void closesWorkLogWhenRequestThrows() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(HOST, 0)));
        when(identities.open(OWNER, null, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(values("app", "가짜톡", "name", "가짜이름"), 55L)));

        assertThatThrownBy(() -> submit(values("carrier", "선택지에 없는 값"))).isInstanceOf(ApiException.class);

        verify(workLogs).finished(55L, WorkLogResult.FAILED);
        verify(driver, never()).open(any(), any());
    }


    @Test
    @DisplayName("꺼낸 뒤 줄이 끊겼거나 다른 카드가 남은 시도를 먼저 잡았으면 연 인증 탭을 닫고 저장값을 넣지 않은 채 모든 칸과 앱을 다시 묻는다")
    void doesNotUseSavedWhenAttemptIsNotReserved() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(HOST, 2)));
        when(identities.open(OWNER, null, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "가짜통신"), 55L)));
        when(identities.reserveAttempt(OWNER, SITE, BrowserRelogin.MAX_ATTEMPTS)).thenReturn(false);

        SimpleAuthCardState state = submit(values());

        assertThat(state.step()).isEqualTo(Step.FORM);
        assertThat(state.fields()).hasSize(plan.fields().size());
        assertThat(state.apps()).isNotEmpty();
        assertThat(state.saved()).isFalse();
        verify(screens, never()).request(any(), any(), any(), any(), any());
        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        assertThat(released.get()).isEqualTo(1);
        verify(identities).record(OWNER, SITE, SavedLoginEvent.BLOCKED, SavedLoginReason.RATE_LIMITED);
        verify(workLogs).finished(55L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("시도를 잡는 쓰기가 실패해도 연 인증 탭을 닫고 잠금을 놓으며 저장값을 넣지 않는다")
    void closesTabWhenAttemptReserveThrows() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(HOST, 0)));
        when(identities.open(OWNER, null, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "가짜통신"), 55L)));
        when(identities.reserveAttempt(OWNER, SITE, BrowserRelogin.MAX_ATTEMPTS)).thenThrow(new IllegalStateException("write failed"));

        SimpleAuthCardState state = submit(values());

        assertThat(state.step()).isEqualTo(Step.FORM);
        verify(screens, never()).request(any(), any(), any(), any(), any());
        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        assertThat(released.get()).isEqualTo(1);
        verify(workLogs).finished(55L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("1시간 상한을 넘은 저장값은 꺼내지 않고 막은 기록을 남긴다")
    void blocksRateLimitedIdentity() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(HOST, BrowserRelogin.MAX_ATTEMPTS)));

        SimpleAuthCardState state = submit(values());

        assertThat(state.step()).isEqualTo(Step.FORM);
        verify(identities).record(OWNER, SITE, SavedLoginEvent.BLOCKED, SavedLoginReason.RATE_LIMITED);
        verify(identities, never()).open(any(), any(), any());
    }


    @Test
    @DisplayName("결제에 넣을 정보를 받는 카드는 인증 탭을 열지 않고 저장만 한 뒤 끝나며, 저장하지 못하면 끝내지 않는다")
    void savesPaymentIdentityWithoutOpeningTab() {
        var saving = SimpleAuthPlan.parse(SimpleAuthPlan.savedForPayment(HOST).json()).orElseThrow();
        var form = auths.view(browser(OWNER), key, SITE, saving);
        assertThat(form.savesOnly()).isTrue();
        assertThat(form.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactly("phone", "birth");
        when(identities.saveForPayment(eq(OWNER), eq(SITE), eq(HOST), any())).thenReturn(SaveOutcome.UNAVAILABLE, SaveOutcome.SAVED);

        assertThatThrownBy(() -> auths.submit(browser(OWNER), key, SITE, saving, STUCK, values("phone", "01000001234", "birth", "19900101"), null))
            .isInstanceOf(ApiException.class);
        assertThat(auths.view(browser(OWNER), key, SITE, saving).step()).isEqualTo(Step.FORM);

        var done = auths.submit(browser(OWNER), key, SITE, saving, STUCK, values("phone", "01000001234", "birth", "19900101"), null);

        assertThat(done.step()).isEqualTo(Step.DONE);
        assertThat(JSON.writeValueAsString(done)).doesNotContain("01000001234", "19900101");
        verify(driver, never()).open(any(), any());
        verify(screens, never()).request(any(), any(), any(), any(), any());
    }


    /** 이름과 여섯 자리나 여덟 자리 생년월일을 묻는 간편인증 화면이다. */
    private static SimpleAuthPlan birthPlan(int digits) {
        return new SimpleAuthPlan(HOST, List.of(new SimpleAuthPlan.Target("sig-app-1", "가짜톡")),
            List.of(new SimpleAuthPlan.Field("name", new SimpleAuthPlan.Target("sig-name", "이름"), List.of()),
                new SimpleAuthPlan.Field("birth", new SimpleAuthPlan.Target("sig-birth", "생년월일"), List.of(), digits)),
            new SimpleAuthPlan.Target("sig-submit", "인증 요청"), null);
    }


    /** 화면에 넣은 생년월일을 모은다. 넣은 뒤 지우므로 부르는 순간에 읽는다. */
    private List<String> filledBirths(SimpleAuthPlan asked) {
        List<String> filled = new ArrayList<>();
        when(screens.request(eq(browser(OWNER)), any(), eq(asked), anyString(), any())).thenAnswer(call -> {
            filled.add(new String(call.<SimpleAuthValues>getArgument(4).get("birth").orElseThrow(), StandardCharsets.UTF_8));
            return Optional.of(new SimpleAuthRequested(1001, "https://" + HOST + "/simple", "F1", false));
        });
        return filled;
    }


    private void savedIdentity(String... pairs) {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(HOST, 0)));
        when(identities.open(eq(OWNER), any(), eq(SITE))).thenAnswer(call -> Optional.of(new SavedIdentityOpened(values(pairs), 5L)));
    }


    @Test
    @DisplayName("결제에 쓰려고 여덟 자리로 저장한 생년월일을 간편인증 화면이 묻는 자릿수로 바꿔 넣는다")
    void fillsSavedBirthInAskedDigits() {
        savedIdentity("app", "가짜톡", "name", "가짜이름", "birth", "19900101");
        for (int digits : new int[] {6, 8}) {
            SimpleAuthPlan asked = birthPlan(digits);
            List<String> filled = filledBirths(asked);

            assertThat(auths.auto(browser(OWNER), UUID.randomUUID(), SITE, asked, STUCK, 3L)).isEqualTo(SimpleAuthAuto.REQUESTED);
            assertThat(filled).containsExactly(digits == 6 ? "900101" : "19900101");
        }
    }


    @Test
    @DisplayName("여섯 자리만 저장돼 있는데 화면이 여덟 자리를 물으면 인증 탭을 열지 않고 생년월일만 카드로 묻는다")
    void asksBirthWhenSavedDigitsAreTooFew() {
        savedIdentity("app", "가짜톡", "name", "가짜이름", "birth", "900101");

        SimpleAuthCardState state = auths.submit(browser(OWNER), key, SITE, birthPlan(8), STUCK, values(), null);

        assertThat(state.step()).isEqualTo(Step.FORM);
        assertThat(state.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactly("birth");
        verify(driver, never()).open(any(), any());
    }


    @Test
    @DisplayName("여섯 자리를 묻는 화면에서 다른 칸만 새로 받아 저장할 때도 저장했던 여덟 자리 생년월일은 줄지 않는다")
    void keepsSavedBirthWhenSavingAgain() {
        savedIdentity("app", "가짜톡", "birth", "19900101");
        SimpleAuthPlan asked = birthPlan(6);
        List<String> filled = filledBirths(asked);
        when(screens.watch(eq(browser(OWNER)), any(), eq(asked), any())).thenReturn(SimpleAuthWatch.DONE);

        auths.submit(browser(OWNER), key, SITE, asked, STUCK, values("name", "가짜이름"), null);
        auths.view(browser(OWNER), key, SITE, asked);

        assertThat(filled).containsExactly("900101");
        ArgumentCaptor<SimpleAuthValues> kept = ArgumentCaptor.forClass(SimpleAuthValues.class);
        verify(identities).save(eq(OWNER), eq(SITE), eq(HOST), kept.capture());
        assertThat(kept.getValue().get("birth")).hasValueSatisfying(value -> assertThat(value).asString(StandardCharsets.UTF_8).isEqualTo("19900101"));
    }
}
