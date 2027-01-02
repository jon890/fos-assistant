package com.bifos.assistant.browser.simpleauth.application;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.simpleauth.application.service.ModelScreenText;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthAgreed;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthRefused;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthJudged;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;

import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityOpened;
import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityTarget;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthMoved;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityCarrier;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthToggle;
import com.bifos.assistant.browser.simpleauth.domain.type.SimpleAuthWindow;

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
import java.util.function.Supplier;
import java.util.concurrent.ConcurrentHashMap;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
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
    private static final String SECRET_BACK = "fake-rrn-back-0000000";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SimpleAuthScreens screens = mock(SimpleAuthScreens.class);
    private final SavedIdentities identities = mock(SavedIdentities.class);
    private final SavedLoginWorkLogs workLogs = mock(SavedLoginWorkLogs.class);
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
    private final SimpleAuthJudge judge = mock(SimpleAuthJudge.class);
    private final HeldIdentities held = new HeldIdentities(clock);
    private final SimpleAuths auths = new SimpleAuths(screens, judge, identities, workLogs, held, clock, events);
    private final UUID key = UUID.randomUUID();
    private final SimpleAuthPlan plan = new SimpleAuthPlan(HOST,
        List.of(new SimpleAuthPlan.Target("sig-app-1", "가짜톡"), new SimpleAuthPlan.Target("sig-app-2", "가짜패스")),
        List.of(new SimpleAuthPlan.Field("name", new SimpleAuthPlan.Target("sig-name", "이름"), List.of()),
            new SimpleAuthPlan.Field("rrn_back", new SimpleAuthPlan.Target("sig-rrn", "주민등록번호 뒷자리"), List.of()),
            new SimpleAuthPlan.Field("carrier", new SimpleAuthPlan.Target("sig-carrier", "통신사"), List.of("SKT", "KT"))),
        new SimpleAuthPlan.Target("sig-submit", "인증 요청"), null);


    @BeforeEach
    void setUp() {
        when(screens.adopt(browser(OWNER), STUCK, HOST)).thenAnswer(call -> Optional.of(new LoginTab(STUCK, HOST, released::incrementAndGet, "https://" + HOST + "/simple", STUCK)));
        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any()))
            .thenReturn(Optional.of(new SimpleAuthRequested(1001, "https://" + HOST + "/simple", "F1", false)));
        when(screens.after(eq(browser(OWNER)), any(), any(), anyBoolean())).thenReturn(screen("승인을 기다려요"));
        judged(SimpleAuthJudged.Outcome.SENT, "");
        when(screens.clearAndClose(eq(browser(OWNER)), any())).thenReturn(true);
        when(identities.target(OWNER, SITE)).thenReturn(Optional.empty());
        when(identities.reserveAttempt(OWNER, SITE, BrowserRelogin.MAX_ATTEMPTS)).thenReturn(true);
        when(identities.save(eq(OWNER), eq(SITE), any(), any(), any())).thenReturn(SaveOutcome.SAVED);
        when(identities.saving(OWNER)).thenReturn(true);
    }


    private static Optional<LoginScreenDigest> screen(String text) {
        return Optional.of(new LoginScreenDigest(List.of(new LoginScreenDigest.Text(0, text, 0, 0, false)), List.of()));
    }


    private void shows(String text) {
        when(screens.after(eq(browser(OWNER)), any(), any(), anyBoolean())).thenReturn(screen(text));
    }


    /** 요청을 확인한 화면이 바뀌어 잠시 그대로인 뒤에 읽은 카드다. */
    private SimpleAuthCardState viewMoved(String text) {
        view();
        shows(text);
        view();
        now = now.plusSeconds(2);
        return view();
    }


    private void judged(SimpleAuthJudged.Outcome outcome, String reason) {
        when(judge.judge(eq(OWNER), any(), anyBoolean(), eq(SITE), any(), any())).thenReturn(new SimpleAuthJudged(outcome, reason));
    }


    static SimpleAuthValues values(String... pairs) {
        Map<String, byte[]> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put(pairs[i], pairs[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return new SimpleAuthValues(values);
    }


    private static SimpleAuthValues full() {
        return values("app", "a1", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT");
    }


    private SimpleAuthCardState submit(SimpleAuthValues values) {
        return auths.submit(browser(OWNER), key, SITE, plan, STUCK, values, null, 40L);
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
        verify(screens, never()).adopt(any(), any(), any());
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
    @DisplayName("사용자가 대화에서 앱을 말했으면 저장한 본인 정보가 없어도 카드가 앱을 묻지 않고, 앱 없이 제출해도 말한 앱으로 요청한다. 빠지면 말한 앱과 다른 앱으로 요청이 간다")
    void doesNotAskAppSaidInConversation() {
        SimpleAuthPlan said = new SimpleAuthPlan(HOST, plan.apps(), plan.fields(), plan.submit(), plan.apps().get(1));
        when(screens.request(eq(browser(OWNER)), any(), eq(said), anyString(), any()))
            .thenReturn(Optional.of(new SimpleAuthRequested(1001, "https://" + HOST + "/simple", "F1", false)));

        SimpleAuthCardState first = auths.view(browser(OWNER), key, SITE, said);
        SimpleAuthCardState partial = auths.submit(browser(OWNER), key, SITE, said, STUCK, values("name", "가짜이름"), null, 40L);
        SimpleAuthCardState sent = auths.submit(browser(OWNER), key, SITE, said, STUCK,
            values("name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT"), null, 40L);

        assertThat(first.apps()).as("처음 연 카드").isEmpty();
        assertThat(first.fields()).hasSize(3);
        assertThat(partial.apps()).as("일부만 넣어 다시 묻는 카드").isEmpty();
        assertThat(sent.step()).isEqualTo(Step.APPROVAL);
        verify(screens).request(eq(browser(OWNER)), any(), eq(said), eq("가짜패스"), any());
    }


    @Test
    @DisplayName("말한 앱이 화면의 앱 목록에 없거나 앱을 말하지 않았으면 카드가 앱을 묻고, 앱 없이 제출하면 서버가 짐작해 고르지 않고 다시 묻는다")
    void asksAppWhenSaidAppIsNotOnScreen() {
        SimpleAuthPlan.Target absent = new SimpleAuthPlan.Target("sig-app-9", "없는패스");
        SimpleAuthPlan elsewhere = new SimpleAuthPlan(HOST, plan.apps(), plan.fields(), plan.submit(), absent);
        SimpleAuthPlan noList = new SimpleAuthPlan(HOST, List.of(), plan.fields(), plan.submit(), absent);
        // 받은 값은 제출이 끝나면 지워지므로 제출마다 새로 만든다
        Supplier<SimpleAuthValues> withoutApp = () -> values("name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT");

        for (SimpleAuthPlan each : List.of(elsewhere, plan)) {
            UUID card = UUID.randomUUID();
            assertThat(auths.view(browser(OWNER), card, SITE, each).apps()).extracting(SimpleAuthCardState.App::id).containsExactly("a0", "a1");
            SimpleAuthCardState again = auths.submit(browser(OWNER), card, SITE, each, STUCK, withoutApp.get(), null, 40L);
            assertThat(again.step()).isEqualTo(Step.FORM);
            assertThat(again.apps()).extracting(SimpleAuthCardState.App::id).containsExactly("a0", "a1");
        }
        assertThat(auths.submit(browser(OWNER), UUID.randomUUID(), SITE, noList, STUCK, withoutApp.get(), null, 40L).step()).as("앱 목록이 없는 화면").isEqualTo(Step.FORM);
        verify(screens, never()).request(any(), any(), any(), any(), any());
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
    @DisplayName("승인을 기다리기 시작한 때와 카드가 닫혀 기다림이 끝난 때를 로그인 카드에 알린다")
    void tellsLoginCardsWhenWaitingStartsAndEnds() {
        submit(full());
        verify(events).publishEvent(new SimpleAuthMoved(OWNER, SITE, true));
        verify(events, never()).publishEvent(new SimpleAuthMoved(OWNER, SITE, false));

        auths.end(key, false);

        verify(events).publishEvent(new SimpleAuthMoved(OWNER, SITE, false));
    }


    @Test
    @DisplayName("창을 비서에게 돌려주면 비서가 남은 단추를 누르는 동안 로그인이 끝날 수 있다고 로그인 카드에 알린다")
    void tellsLoginCardsLoginMayFinishAfterHandBack() {
        submit(full());

        auths.end(key, true);

        verify(events).publishEvent(new SimpleAuthMoved(OWNER, SITE, false, now.plus(SimpleAuths.LIFETIME)));
    }


    @Test
    @DisplayName("비서에게 돌려주고 닫은 카드를 이어 가지 못해 다시 열면, 끝난 상태로 보이고 다시 눌러도 인증을 또 요청하지 않는다")
    void reopenedCardDoesNotRequestAgain() {
        submit(full());
        auths.end(key, true);

        auths.reopened(key);

        assertThat(view().step()).isEqualTo(Step.DONE);
        assertThat(submit(full()).step()).isEqualTo(Step.DONE);
        verify(screens).adopt(browser(OWNER), STUCK, HOST);
        auths.end(key, true);
        assertThatThrownBy(this::view).as("다시 마치면 닫힌다").isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("비서에게 창을 돌려준 뒤 이어 가지 못해 다시 열린 카드를 그만두면, 본인 정보가 든 창을 비우고 닫는다")
    void stoppingReopenedCardClosesReturnedWindow() {
        submit(full());
        auths.end(key, true);
        verify(screens, never()).clearAndClose(any(), any());

        auths.reopened(key);
        auths.end(key, false);

        verify(screens).clearAndClose(eq(browser(OWNER)), any());
    }


    @Test
    @DisplayName("비서에게 창을 돌려준 뒤 다시 열린 카드는 10분이 지나도 빈 입력으로 돌아가 인증을 또 요청하지 않고, 그때 그만둬도 본인 정보가 든 창을 비우고 닫는다")
    void reopenedCardStaysDoneAfterLifetime() {
        submit(full());
        now = now.plus(Duration.ofMinutes(4));
        auths.end(key, true);
        auths.reopened(key);

        for (int i = 0; i < 3; i++) {
            now = now.plus(Duration.ofMinutes(7));
            auths.expire();
            assertThat(view().step()).isEqualTo(Step.DONE);
        }
        assertThat(submit(full()).step()).isEqualTo(Step.DONE);
        now = now.plus(Duration.ofMinutes(11));
        auths.end(key, false);

        verify(screens).adopt(browser(OWNER), STUCK, HOST);
        verify(screens).clearAndClose(eq(browser(OWNER)), any());
    }


    @Test
    @DisplayName("카드에서 보낸 요청을 사이트가 받지 않은 뒤 비서가 이어받기 전에 그만두면, 본인 정보가 든 창을 비우고 닫는다")
    void stoppingRefusedCardClosesWindow() {
        judged(SimpleAuthJudged.Outcome.REFUSED, "필수항목 동의 하여야 합니다");
        submit(full());
        assertThat(view().notice()).isEqualTo("refused");
        now = now.plus(Duration.ofMinutes(11));
        auths.expire();
        verify(screens, never()).clearAndClose(any(), any());

        auths.end(key, false);

        verify(screens).clearAndClose(eq(browser(OWNER)), any());
    }


    @Test
    @DisplayName("그만둬서 닫은 카드를 다시 열면 앞 기록 없이 새로 준비한다")
    void reopenedCardAfterStopStartsOver() {
        submit(full());
        auths.end(key, false);

        auths.reopened(key);

        assertThat(view().step()).isEqualTo(Step.FORM);
    }


    @Test
    @DisplayName("사이트가 간편인증 요청을 받지 않아 끝나도 승인 기다림이 끝났다고 로그인 카드에 알린다")
    void tellsLoginCardsWhenRequestIsRefused() {
        judged(SimpleAuthJudged.Outcome.REFUSED, "필수항목 동의 하여야 합니다");
        submit(full());

        view();

        verify(events).publishEvent(new SimpleAuthMoved(OWNER, SITE, true));
        verify(events).publishEvent(new SimpleAuthMoved(OWNER, SITE, false));
    }


    @Test
    @DisplayName("요청이 나간 것을 확인하면 승인을 기다리는 동안 주민등록번호 뒷자리를 뺀 본인 정보를 받은 때와 함께 저장한다")
    void savesOnceRequested() {
        Instant received = now;
        submit(full());

        assertThat(view().step()).isEqualTo(Step.APPROVAL);

        ArgumentCaptor<SimpleAuthValues> saved = ArgumentCaptor.forClass(SimpleAuthValues.class);
        verify(identities).save(eq(OWNER), eq(SITE), saved.capture(), eq(EnumSet.of(IdentityCarrier.SKT, IdentityCarrier.KT)), eq(received));
        assertThat(saved.getValue().fields()).containsExactlyInAnyOrder("app", "name", "carrier");
        assertThat(new String(saved.getValue().get("app").orElseThrow(), StandardCharsets.UTF_8)).isEqualTo("가짜패스");
        assertThat(viewMoved("인증 완료를 눌러 주세요").notice()).isEqualTo("saved");
        verify(identities).save(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("승인을 기다리던 화면이 바뀌어 그대로면 끝났는지 판정하지 않고 창을 둔 채 잠금만 놓는다")
    void handsWindowBackWhenScreenChanges() {
        submit(full());
        view();
        shows("로그인을 유지할까요? 유지하면 광고 수신에도 동의합니다");

        assertThat(view().step()).as("바뀐 직후에는 더 본다").isEqualTo(Step.APPROVAL);
        now = now.plusSeconds(2);
        assertThat(view().step()).isEqualTo(Step.DONE);

        verify(screens, never()).clearAndClose(any(), any());
        verify(judge).judge(any(), any(), anyBoolean(), any(), any(), any());
        assertThat(released.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("남은 시간 숫자만 바뀌거나 화면을 잠시 읽지 못하면 비서를 다시 열지 않는다")
    void keepsWaitingWhileOnlyNumbersChange() {
        shows("남은 시간 04:59");
        submit(full());
        view();
        shows("남은 시간 03:10");
        view();
        now = now.plusSeconds(2);
        assertThat(view().step()).isEqualTo(Step.APPROVAL);

        when(screens.after(eq(browser(OWNER)), any(), any(), anyBoolean())).thenReturn(Optional.empty());
        assertThat(view().step()).isEqualTo(Step.APPROVAL);
    }


    @Test
    @DisplayName("한 사이트에서 화면이 바뀐 것만으로는 비서를 세 번까지만 다시 열고, 그 뒤에는 사람이 마쳤다고 할 때 연다")
    void returnsAtMostThreeTimes() {
        for (int i = 0; i < 4; i++) {
            UUID card = UUID.randomUUID();
            shows("승인을 기다려요");
            auths.submit(browser(OWNER), card, SITE, plan, STUCK, full(), null, 40L);
            auths.view(browser(OWNER), card, SITE, plan);
            shows("바뀐 화면");
            auths.view(browser(OWNER), card, SITE, plan);
            now = now.plusSeconds(2);
            assertThat(auths.view(browser(OWNER), card, SITE, plan).step()).isEqualTo(i < 3 ? Step.DONE : Step.APPROVAL);
            auths.end(card, true);
        }
        verify(screens, never()).clearAndClose(any(), any());
        assertThat(released.get()).isEqualTo(4);
    }


    @Test
    @DisplayName("새로 연 창이 아니면 값을 묻기 전에 새 창을 열고, 그 창에서 같은 사이트면 다시 열지 않는다")
    void preparesFreshWindowOnce() {
        when(screens.reopen(browser(OWNER), STUCK)).thenReturn(Optional.of("NEW1"));

        assertThat(auths.prepare(browser(OWNER), STUCK, SITE)).isEqualTo(SimpleAuthWindow.REOPENED);
        assertThat(auths.prepare(browser(OWNER), "NEW1", SITE)).isEqualTo(SimpleAuthWindow.READY);
        assertThat(auths.prepare(browser(OWNER), "NEW1", "other.example")).as("다른 사이트로 옮겨 감").isEqualTo(SimpleAuthWindow.FAILED);
        assertThat(auths.prepare(browser(8L), "NEW1", SITE)).as("다른 사용자").isEqualTo(SimpleAuthWindow.FAILED);
    }


    @Test
    @DisplayName("넣은 본인 정보는 비서에게 줄 글에서 30분 동안 가리고, 휴대폰 뒤 네 자리와 같은 가격은 그대로 둔다")
    void masksFilledIdentityForAssistant() {
        assertThat(held.of(OWNER)).isEmpty();
        held.hold(OWNER, values("name", "가짜이름", "phone", "01000001234"));

        assertThat(new ModelScreenText(held).text(OWNER, "가짜이름 님 010-0000-1234, 1,234원 1234")).isEqualTo("[입력한 값] 님 [입력한 값], 1,234원 1234");
        now = now.plus(HeldIdentities.LIFETIME);
        assertThat(held.of(OWNER)).isEmpty();
    }


    @Test
    @DisplayName("다른 사이트에 다른 칸을 넣어도 앞서 넣은 본인 정보를 함께 가리고, 기한이 지나면 점검이 지운다")
    void keepsEarlierIdentityMasked() {
        held.hold(OWNER, values("name", "가짜이름", "birth", "19900101"));
        now = now.plusSeconds(60);
        held.hold(OWNER, values("name", "가짜이름", "phone", "01000001234"));

        assertThat(new ModelScreenText(held).text(OWNER, "1990-01-01 010-0000-1234")).isEqualTo("[입력한 값] [입력한 값]");
        now = now.plus(HeldIdentities.LIFETIME).minusSeconds(60);
        auths.expire();
        assertThat(new ModelScreenText(held).text(OWNER, "1990-01-01 010-0000-1234")).as("먼저 넣은 것만 지났다").isEqualTo("1990-01-01 [입력한 값]");
        now = now.plusSeconds(60);
        auths.expire();
        assertThat(ReflectionTestUtils.getField(held, "entries")).as("다시 찾지 않아도 메모리에 남지 않는다").isEqualTo(Map.of());
    }


    @Test
    @DisplayName("승인 기다림이 5분을 넘으면 칸을 비우고 인증 탭을 닫은 뒤 승인을 받지 못했다고 알린다")
    void expiresAfterFiveMinutes() {
        submit(full());
        assertThat(view().step()).as("요청이 나간 것을 화면으로 확인했다").isEqualTo(Step.APPROVAL);
        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);

        SimpleAuthCardState state = view();

        assertThat(state.step()).isEqualTo(Step.EXPIRED);
        assertThat(state.notice()).isEqualTo("expired");
        verify(screens).clearAndClose(eq(browser(OWNER)), any());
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

        assertThat(view().step()).isEqualTo(Step.APPROVAL);
        assertThat(submit(full()).step()).as("카드를 다시 눌러도 기다린다").isEqualTo(Step.APPROVAL);
        assertThat(view().notice()).as("요청했다고 하지 않는다").isEqualTo("unsure");
        SimpleAuthCardState moved = viewMoved("바뀐 화면");
        assertThat(moved.step()).isEqualTo(Step.DONE);
        assertThat(moved.notice()).isEqualTo("unsure");

        verify(identities, never()).save(any(), any(), any(), any(), any());
        verify(screens, never()).clearAndClose(any(), any());
        assertThat(released.get()).as("비서가 읽게 잠금을 놓는다").isEqualTo(1);
        verify(screens).request(any(), any(), any(), any(), any());
        verify(events, never()).publishEvent(any(SimpleAuthUnconfirmed.class));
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
        assertThat(view().step()).as("요청이 나간 것을 화면으로 확인했다").isEqualTo(Step.APPROVAL);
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
        view();
        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);
        assertThat(view().step()).isEqualTo(Step.EXPIRED);

        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any())).thenReturn(Optional.empty());
        assertThat(auths.submit(browser(OWNER), UUID.randomUUID(), SITE, plan, STUCK, full(), null, 40L).step()).as("보내지 못함").isEqualTo(Step.DONE);

        verify(events, never()).publishEvent(any(SimpleAuthUnconfirmed.class));
    }


    @Test
    @DisplayName("갔는지 모르는 카드를 사람이 스스로 닫으면 인증 탭만 정리하고 따로 알리지 않는다")
    void doesNotTellWhenPersonClosesUnsureCard() {
        submitUnsure();

        auths.end(key, false);

        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        verify(events, never()).publishEvent(any(SimpleAuthUnconfirmed.class));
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
        assertThat(auths.submit(browser(OWNER), UUID.randomUUID(), SITE, plan, STUCK, full(), null, 40L).step()).isEqualTo(Step.DONE);
        assertThat(auths.unconfirmedAt(OWNER, SITE)).as("보내지 못함").isPresent();

        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any()))
            .thenReturn(Optional.of(new SimpleAuthRequested(1002, "https://" + HOST + "/simple", "F1", false)));
        assertThat(auths.submit(browser(OWNER), UUID.randomUUID(), SITE, plan, STUCK, full(), null, 40L).step()).isEqualTo(Step.APPROVAL);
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

        assertThat(viewMoved("바뀐 화면").step()).isEqualTo(Step.DONE);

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
        assertThat(view().step()).as("요청이 나간 것을 화면으로 확인했다").isEqualTo(Step.APPROVAL);
        now = now.plus(Duration.ofMinutes(6));
        auths.expire();

        assertThat(auths.endedUnconfirmed(OWNER, key)).isFalse();
        assertThat(auths.unconfirmedAt(OWNER, SITE)).isEmpty();
    }


    @Test
    @DisplayName("저장한 본인 정보로 요청하다 응답을 잃으면 모른다고 돌려주고, 화면이 넘어가도 작업 기록을 성공으로 적지 않는다")
    void autoReturnsUnsure() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT"), 55L)));
        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any()))
            .thenReturn(Optional.of(new SimpleAuthRequested(1001, "https://" + HOST + "/simple", "F1", true)));

        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.UNSURE);

        viewMoved("바뀐 화면");
        verify(workLogs).finished(55L, WorkLogResult.UNKNOWN);
        verify(identities, never()).record(OWNER, SavedLoginEvent.USED, null);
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

        verify(screens, never()).adopt(any(), any(), any());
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
        verify(screens).adopt(browser(OWNER), STUCK, HOST);
    }


    @Test
    @DisplayName("사람이 마쳤다고 닫으면 화면이 그대로여도 요청을 확인해 저장하고 창을 비서에게 돌려준다")
    void handsBackWhenPersonIsDone() {
        submit(full());

        auths.end(key, true);

        verify(identities).save(eq(OWNER), eq(SITE), any(), any(), any());
        verify(screens, never()).clearAndClose(any(), any());
    }


    @Test
    @DisplayName("그사이 화면이 바뀌어 넣지 못했으면 창을 둔 채 비서가 다시 읽게 하고, 사이트가 거절했다고 하지 않는다")
    void returnsWhenNotFilled() {
        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any())).thenReturn(Optional.empty());

        SimpleAuthCardState state = submit(full());

        assertThat(state.step()).isEqualTo(Step.DONE);
        assertThat(auths.notFilled(key)).isTrue();
        verify(screens, never()).clearAndClose(any(), any());
        assertThat(released.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("고를 칸의 값이 화면 선택지에 없으면 거절하고 인증 탭을 열지 않는다")
    void rejectsUnknownOption() {
        assertThatThrownBy(() -> submit(values("app", "a0", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "없는통신")))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        verify(screens, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("저장한 본인 정보가 있으면 빈 요청만으로 저장값과 저장한 앱으로 요청하고, 끝나면 쓴 기록을 남긴다")
    void fillsFromSavedIdentity() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT", "phone", "01000001234"), 55L)));

        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.REQUESTED);

        ArgumentCaptor<SimpleAuthValues> filled = ArgumentCaptor.forClass(SimpleAuthValues.class);
        verify(screens).request(eq(browser(OWNER)), any(), eq(plan), eq("가짜톡"), filled.capture());
        verify(identities).reserveAttempt(OWNER, SITE, 3);
        assertThat(view().step()).isEqualTo(Step.APPROVAL);
        assertThat(view().saved()).isTrue();

        assertThat(viewMoved("바뀐 화면").step()).isEqualTo(Step.DONE);
        verify(identities).record(OWNER, SavedLoginEvent.USED, null);
        verify(identities, never()).save(any(), any(), any(), any(), any());
    }


    private SimpleAuthPlan genderPlan() {
        SimpleAuthPlan.Target app = plan.apps().getFirst();
        var gender = new SimpleAuthPlan.Field("gender", new SimpleAuthPlan.Target("sig-gender", "성별"), List.of("가온", "누리"), null,
            new SimpleAuthPlan.GenderOptions(new SimpleAuthPlan.Target(null, "가온"), new SimpleAuthPlan.Target(null, "누리")));
        var genderPlan = new SimpleAuthPlan(HOST, List.of(app), List.of(gender), plan.submit(), app);
        when(screens.request(eq(browser(OWNER)), any(), eq(genderPlan), eq(app.label()), any())).thenAnswer(call -> {
            SimpleAuthValues supplied = call.getArgument(4);
            assertThat(supplied.get("gender")).hasValueSatisfying(bytes -> assertThat(bytes).isEqualTo("FEMALE".getBytes(StandardCharsets.UTF_8)));
            assertThat(supplied.get("gender_digit")).isEmpty();
            return Optional.of(new SimpleAuthRequested(1001, "https://" + HOST + "/simple", "F1", false));
        });
        return genderPlan;
    }


    @Test
    @DisplayName("가린 성별 선택지를 번호 순서로 짐작한 요청은 거절하고 같은 탭에서 실제로 읽은 번호와 이름이 맞으면 받는다")
    void requiresSeenLabelsForPreviouslyMaskedChoices() {
        var male = new SimpleAuthPlan.Target("sig-male", "가온");
        var female = new SimpleAuthPlan.Target("sig-female", "누리");
        var field = new SimpleAuthPlan.Field("gender", male, List.of(), null, new SimpleAuthPlan.GenderOptions(male, female));
        var genderPlan = new SimpleAuthPlan(HOST, plan.apps(), List.of(field), plan.submit(), null);
        var mapping = new SimpleAuthRequest.Field(null, "gender", null, new SimpleAuthRequest.GenderOptions("e3", "e2"));
        var request = new SimpleAuthRequest(List.of("e1"), List.of(mapping), "e4", null);
        held.hold(OWNER, values("gender", "FEMALE"), HOST, List.of("가온", "누리"));

        assertThat(auths.genderChoicesHidden(OWNER, 99L, STUCK, genderPlan, request)).isTrue();

        held.rememberChoices(OWNER, 99L, STUCK, HOST, Map.of("e2", List.of("누리"), "e3", List.of("가온")));
        assertThat(auths.genderChoicesHidden(OWNER, 99L, "OTHER", genderPlan, request)).isTrue();
        assertThat(auths.genderChoicesHidden(OWNER, 99L, STUCK, genderPlan, request)).isFalse();

        held.rememberChoices(OWNER, 99L, STUCK, HOST, Map.of("e2", List.of("가온"), "e3", List.of("누리")));
        assertThat(auths.genderChoicesHidden(OWNER, 99L, STUCK, genderPlan, request)).isTrue();
        verify(screens, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("저장한 성별을 묻지 않고 넣으며 카드 응답에 성별이나 사이트 선택지를 싣지 않는다")
    void usesSavedGenderWithoutDisclosingTheChoice() {
        SimpleAuthPlan genderPlan = genderPlan();
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(values("gender", "FEMALE", "gender_digit", "1"), 55L)));

        assertThat(auths.auto(browser(OWNER), key, SITE, genderPlan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.REQUESTED);

        SimpleAuthCardState view = auths.view(browser(OWNER), key, SITE, genderPlan);
        assertThat(view.step()).isEqualTo(Step.APPROVAL);
        assertThat(view.fields()).isEmpty();
        assertThat(JSON.writeValueAsString(view)).doesNotContain("FEMALE", "누리", "가온");
        assertThat(new ModelScreenText(held).text(OWNER, HOST, "가온입니다. 누리입니다.")).doesNotContain("가온", "누리");
        verify(identities, never()).save(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("지원하는 성별 목록과 이름 칸이 함께 있으면 저장한 이름은 빼고 성별만 묻고 인증은 보내지 않는다")
    void asksOnlyMissingGenderAlongsideSavedName() {
        SimpleAuthPlan gender = genderPlan();
        var combined = new SimpleAuthPlan(HOST, gender.apps(), List.of(plan.fields().getFirst(), gender.fields().getFirst()), plan.submit(), gender.chosen());
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(values("name", "가짜이름", "gender_digit", "1"), 55L)));

        assertThat(auths.auto(browser(OWNER), key, SITE, combined, STUCK, 99L)).isEqualTo(SimpleAuthAuto.NOT_SENT);
        SimpleAuthCardState form = auths.view(browser(OWNER), key, SITE, combined);
        assertThat(form.step()).isEqualTo(Step.FORM);
        assertThat(form.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactly("gender");
        assertThat(JSON.writeValueAsString(form)).doesNotContain("가짜이름", "가온", "누리");
        verify(screens, never()).request(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("성별이 없으면 주민등록번호 뒷자리 첫 숫자가 있어도 카드가 성별을 묻고 고른 값만 저장한다")
    void asksAndSavesGender() {
        SimpleAuthPlan genderPlan = genderPlan();
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(values("gender_digit", "1"), 55L)));
        assertThat(auths.auto(browser(OWNER), key, SITE, genderPlan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.NOT_SENT);
        SimpleAuthCardState form = auths.view(browser(OWNER), key, SITE, genderPlan);
        assertThat(form.fields()).singleElement().satisfies(field -> {
            assertThat(field.kind()).isEqualTo("gender");
            assertThat(field.options()).containsExactly("MALE", "FEMALE");
        });
        verify(screens, never()).adopt(any(), any(), any());
        assertThat(auths.submit(browser(OWNER), key, SITE, genderPlan, STUCK, values("gender", "FEMALE"), null, 40L).step()).isEqualTo(Step.APPROVAL);
        assertThat(auths.view(browser(OWNER), key, SITE, genderPlan).step()).isEqualTo(Step.APPROVAL);
        ArgumentCaptor<SimpleAuthValues> saved = ArgumentCaptor.forClass(SimpleAuthValues.class);
        verify(identities).save(eq(OWNER), eq(SITE), saved.capture(), any(), eq(now));
        assertThat(saved.getValue().fields()).containsExactlyInAnyOrder("app", "gender");
        assertThat(saved.getValue().get("gender")).hasValueSatisfying(bytes -> assertThat(bytes).isEqualTo("FEMALE".getBytes(StandardCharsets.UTF_8)));
    }


    @Test
    @DisplayName("저장값을 쓴 요청이 끝날 때 사용 기록 저장이 실패해도 잠금을 놓고, 만료면 인증 탭도 닫는다")
    void releasesEvenWhenEndRecordFails() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT"), 55L)));
        doThrow(new IllegalStateException("db")).when(identities).record(any(), any(), any());
        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.REQUESTED);

        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);
        assertThat(view().step()).isEqualTo(Step.EXPIRED);
        verify(screens).clearAndClose(eq(browser(OWNER)), any());
        assertThat(released.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("자동으로 간편인증을 요청한 뒤 카드가 승인 상태를 조회해도 사람 활동 시각은 생기지 않는다")
    void automaticRequestAndPollingDoNotRecordHumanActivity() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, 99L, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT"), 55L)));

        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.REQUESTED);
        assertThat(view().step()).isEqualTo(Step.APPROVAL);

        assertThat(auths.humanActivityAt(browser(OWNER), key)).isEmpty();
    }


    @Test
    @DisplayName("저장한 줄이 없는 사이트는 저장값 없이 빈 카드다")
    void showsEmptyCardForSiteWithoutIdentity() {
        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 99L)).isEqualTo(SimpleAuthAuto.NOT_SENT);

        assertThat(view().saved()).isFalse();
        verify(identities, never()).open(any(), any(), any());
        verify(screens, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("저장값에 없는 칸이 있으면 그 칸만 다시 묻고 인증 탭을 열지 않는다")
    void asksOnlyMissingFields() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, null, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(values("app", "가짜톡", "name", "가짜이름"), 55L)));

        SimpleAuthCardState state = submit(values());

        assertThat(state.step()).isEqualTo(Step.FORM);
        assertThat(state.saved()).isTrue();
        assertThat(state.apps()).isEmpty();
        assertThat(state.fields()).extracting(SimpleAuthCardState.Field::kind).containsExactly("rrn_back", "carrier");
        verify(screens, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("저장값을 꺼낸 뒤 카드가 선택지에 없는 값을 보내 거절되면 꺼낼 때 연 작업 기록을 실패로 끝낸다")
    void closesWorkLogWhenRequestThrows() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, null, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(values("app", "가짜톡", "name", "가짜이름"), 55L)));

        assertThatThrownBy(() -> submit(values("carrier", "선택지에 없는 값"))).isInstanceOf(ApiException.class);

        verify(workLogs).finished(55L, WorkLogResult.FAILED);
        verify(screens, never()).adopt(any(), any(), any());
    }


    @Test
    @DisplayName("꺼낸 뒤 지웠거나 다른 카드가 남은 시도를 먼저 잡았으면 창을 둔 채 저장값을 넣지 않은 채 모든 칸과 앱을 다시 묻는다")
    void doesNotUseSavedWhenAttemptIsNotReserved() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(2)));
        when(identities.open(OWNER, null, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT"), 55L)));
        when(identities.reserveAttempt(OWNER, SITE, BrowserRelogin.MAX_ATTEMPTS)).thenReturn(false);

        SimpleAuthCardState state = submit(values());

        assertThat(state.step()).isEqualTo(Step.FORM);
        assertThat(state.fields()).hasSize(plan.fields().size());
        assertThat(state.apps()).isNotEmpty();
        assertThat(state.saved()).isFalse();
        verify(screens, never()).request(any(), any(), any(), any(), any());
        verify(screens, never()).clearAndClose(any(), any());
        assertThat(released.get()).isEqualTo(1);
        verify(identities).record(OWNER, SavedLoginEvent.BLOCKED, SavedLoginReason.RATE_LIMITED);
        verify(workLogs).finished(55L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("시도를 잡는 쓰기가 실패해도 잠금을 놓으며 저장값을 넣지 않는다")
    void closesTabWhenAttemptReserveThrows() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, null, SITE)).thenReturn(Optional.of(new SavedIdentityOpened(
            values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT"), 55L)));
        when(identities.reserveAttempt(OWNER, SITE, BrowserRelogin.MAX_ATTEMPTS)).thenThrow(new IllegalStateException("write failed"));

        SimpleAuthCardState state = submit(values());

        assertThat(state.step()).isEqualTo(Step.FORM);
        verify(screens, never()).request(any(), any(), any(), any(), any());
        verify(screens, never()).clearAndClose(any(), any());
        assertThat(released.get()).isEqualTo(1);
        verify(workLogs).finished(55L, WorkLogResult.FAILED);
    }


    @Test
    @DisplayName("1시간 상한을 넘은 저장값은 꺼내지 않고 막은 기록을 남긴다")
    void blocksRateLimitedIdentity() {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(BrowserRelogin.MAX_ATTEMPTS)));

        SimpleAuthCardState state = submit(values());

        assertThat(state.step()).isEqualTo(Step.FORM);
        verify(identities).record(OWNER, SavedLoginEvent.BLOCKED, SavedLoginReason.RATE_LIMITED);
        verify(identities, never()).open(any(), any(), any());
    }


    @Test
    @DisplayName("요청 단추를 눌렀어도 사이트가 필수 동의를 하라며 받지 않았으면 승인을 기다리지 않고, 까닭과 창을 남겨 비서가 이어 가게 한다")
    void endsRefusedRequestWithReason() {
        judged(SimpleAuthJudged.Outcome.REFUSED, "필수항목 동의 하여야 합니다");
        submit(full());

        SimpleAuthCardState state = view();

        assertThat(state.step()).isEqualTo(Step.DONE);
        assertThat(state.notice()).isEqualTo("refused");
        assertThat(auths.refusal(key)).contains("필수항목 동의 하여야 합니다");
        assertThat(auths.unconfirmedAt(OWNER, SITE)).as("휴대폰을 확인하라고 하지 않는다").isEmpty();
        verify(screens, never()).clearAndClose(any(), any());
        verify(identities, never()).save(any(), any(), any(), any(), any());
        assertThat(released.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("사이트가 토큰 만료처럼 본인 정보와 상관없는 까닭으로 받지 않았으면 카드에 넣은 정보를 저장해, 다시 청할 때 또 묻지 않는다(2026-12-28 정부24)")
    void savesIdentityWhenRefusalIsNotAboutIt() {
        when(identities.save(any(), any(), any(), any(), any())).thenReturn(SaveOutcome.SAVED);
        when(judge.judge(eq(OWNER), any(), anyBoolean(), eq(SITE), any(), any()))
            .thenReturn(new SimpleAuthJudged(SimpleAuthJudged.Outcome.REFUSED, "토큰 유효 시간이 만료되었습니다", true));
        submit(full());

        SimpleAuthCardState state = view();

        assertThat(state.step()).isEqualTo(Step.DONE);
        assertThat(state.notice()).isEqualTo("refused");
        verify(identities).save(eq(OWNER), eq(SITE), any(), any(), any());
        assertThat(released.get()).isEqualTo(1);
    }


    /** 저장값으로 바로 보낸 요청을 사이트가 받지 않은 뒤, 같은 사이트에 새로 청한 답이다. */
    private SimpleAuthAuto autoAfterRefusal(boolean identityKept) {
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(eq(OWNER), any(), eq(SITE)))
            .thenAnswer(ignored -> Optional.of(new SavedIdentityOpened(values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT"), 55L)));
        when(judge.judge(eq(OWNER), any(), anyBoolean(), eq(SITE), any(), any()))
            .thenReturn(new SimpleAuthJudged(SimpleAuthJudged.Outcome.REFUSED, "까닭", identityKept));
        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 40L)).isEqualTo(SimpleAuthAuto.REFUSED);
        return auths.auto(browser(OWNER), UUID.randomUUID(), SITE, plan, STUCK, 40L);
    }


    @Test
    @DisplayName("사이트가 저장한 본인 정보를 받지 않았으면 그 사이트의 다음 요청은 저장값을 다시 보내지 않고 카드로 모든 칸을 묻는다")
    void asksAgainWhenSavedIdentityIsRefused() {
        assertThat(autoAfterRefusal(false)).isEqualTo(SimpleAuthAuto.NOT_SENT);

        SimpleAuthCardState card = auths.view(browser(OWNER), UUID.randomUUID(), SITE, plan);
        assertThat(card.saved()).isFalse();
        assertThat(card.fields()).isNotEmpty();
        verify(identities, times(1)).open(any(), any(), any());

        when(identities.storedSince(eq(OWNER), any())).thenReturn(true);
        assertThat(auths.auto(browser(OWNER), UUID.randomUUID(), SITE, plan, STUCK, 40L)).as("새 값을 저장하면 다시 저장값으로 보낸다").isEqualTo(SimpleAuthAuto.REFUSED);
    }


    @Test
    @DisplayName("화면 만료처럼 정보와 상관없는 거절이면 다음 요청도 저장한 본인 정보로 보낸다")
    void keepsUsingSavedIdentityWhenRefusalIsNotAboutIt() {
        assertThat(autoAfterRefusal(true)).isEqualTo(SimpleAuthAuto.REFUSED);

        verify(identities, times(2)).open(any(), any(), any());
    }


    @Test
    @DisplayName("요청 뒤의 화면을 두 번 봐도 요청이 나갔는지 모르면 요청했다고 하지 않고, 화면이 넘어가도 본인 정보를 저장하지 않는다")
    void treatsUnprovenRequestAsUnsure() {
        judged(SimpleAuthJudged.Outcome.UNKNOWN, "");
        submit(full());

        assertThat(view().notice()).as("한 번은 더 본다").isNull();
        assertThat(view().notice()).isEqualTo("unsure");
        assertThat(auths.unconfirmedAt(OWNER, SITE)).isPresent();
        assertThat(viewMoved("바뀐 화면").notice()).isEqualTo("unsure");
        verify(judge, times(2)).judge(any(), any(), anyBoolean(), any(), any(), any());
        verify(identities, never()).save(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("판단에 보낼 화면에서 가릴 값에 이름과 주민등록번호 뒷자리를 넣고, 확인이 끝나면 다시 묻지 않는다")
    void masksValuesAndAsksOnce() {
        submit(full());
        view();
        view();

        ArgumentCaptor<HeldIdentity> held = ArgumentCaptor.captor();
        verify(judge).judge(any(), any(), eq(false), any(), any(), held.capture());
        assertThat(held.getValue().shown("가짜이름 " + SECRET_BACK + " 가짜통신 a1")).isEqualTo("[입력한 값] [입력한 값] 가짜통신 a1");
    }


    @Test
    @DisplayName("비서가 바로 보낸 요청을 사이트가 받지 않았으면 도구 결과를 주기 전에 알고 카드를 닫게 한다")
    void tellsAssistantWhenAutoRequestIsRefused() {
        judged(SimpleAuthJudged.Outcome.REFUSED, "필수항목 동의 하여야 합니다");
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, 40L, SITE)).thenAnswer(call -> Optional.of(new SavedIdentityOpened(values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT"), 5L)));

        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 40L)).isEqualTo(SimpleAuthAuto.REFUSED);
        auths.end(key, false);

        verify(screens, never().description("비서가 그 창에서 고쳐 다시 청한다")).clearAndClose(any(), any());
        verify(events).publishEvent(new SimpleAuthRefused(key));
        verify(identities).record(OWNER, SavedLoginEvent.FAILED, SavedLoginReason.SITE_REJECTED);
    }


    @Test
    @DisplayName("응답을 잃어 나갔는지 모르는 요청은 화면이 거절로 보여도 모름으로 두고, 휴대폰을 먼저 확인하라는 기억을 지우지 않는다")
    void keepsUnsureWhenLostRequestLooksRefused() {
        judged(SimpleAuthJudged.Outcome.REFUSED, "필수항목 동의 하여야 합니다");
        submitUnsure();

        view();
        SimpleAuthCardState state = view();

        assertThat(state.step()).isEqualTo(Step.APPROVAL);
        assertThat(state.notice()).isEqualTo("unsure");
        assertThat(auths.refusal(key)).as("비서가 다시 청하지 않는다").isEmpty();
        assertThat(auths.unconfirmedAt(OWNER, SITE)).isPresent();
    }


    @Test
    @DisplayName("고르지 않은 동의가 켜져 멈춘 요청은 승인을 기다리지 않고 창을 둔 채, 그 칸의 이름을 비서에게 준다")
    void tellsAssistantWhenAgreeChanged() {
        when(screens.request(eq(browser(OWNER)), any(), eq(plan), anyString(), any())).thenReturn(Optional.of(SimpleAuthRequested.stopped(List.of("[선택] 소식 받기", "전체 동의"),
            List.of(new SimpleAuthToggle("r0123456789ab", "가짜이름 님의 성별 남 여 → 여")))));
        when(identities.target(OWNER, SITE)).thenReturn(Optional.of(new SavedIdentityTarget(0)));
        when(identities.open(OWNER, 40L, SITE)).thenAnswer(call -> Optional.of(new SavedIdentityOpened(values("app", "가짜톡", "name", "가짜이름", "rrn_back", SECRET_BACK, "carrier", "SKT"), 5L)));

        assertThat(auths.auto(browser(OWNER), key, SITE, plan, STUCK, 40L)).isEqualTo(SimpleAuthAuto.AGREE_CHANGED);

        assertThat(auths.agreeChanged(key)).isTrue();
        assertThat(auths.refusal(key)).contains("[선택] 소식 받기, 전체 동의");
        assertThat(auths.changedRadios(key)).singleElement().satisfies(radio -> {
            assertThat(radio.id()).isEqualTo("r0123456789ab");
            assertThat(radio.label()).as("사이트가 되풀이한 이름은 가린다").contains("성별 남 여 → 여").doesNotContain("가짜이름");
        });
        assertThat(auths.offered(OWNER, SITE, List.of("r0123456789ab", "r999999999999"))).as("알려 준 번호만 이름과 함께 준다").singleElement()
            .satisfies(radio -> assertThat(radio.label()).contains("성별 남 여 → 여").doesNotContain("가짜이름"));
        assertThat(auths.offered(8L, SITE, List.of("r0123456789ab"))).as("다른 사용자").isEmpty();
        assertThat(auths.offered(OWNER, "other.example", List.of("r0123456789ab"))).as("다른 사이트").isEmpty();
        assertThat(view().step()).isEqualTo(Step.DONE);
        assertThat(released.get()).isEqualTo(1);
        verify(events).publishEvent(new SimpleAuthRefused(key));
        verify(judge, never()).judge(any(), any(), anyBoolean(), any(), any(), any());
    }


    /** 필수 동의 하나를 켜고 요청한 카드다. */
    private void submitAgreed(SimpleAuthPlan agreed) {
        when(screens.request(eq(browser(OWNER)), any(), eq(agreed), anyString(), any()))
            .thenReturn(Optional.of(new SimpleAuthRequested(1001, "https://" + HOST + "/simple", "F1", false)));
        assertThat(auths.submit(browser(OWNER), key, SITE, agreed, STUCK, full(), null, 40L).step()).isEqualTo(Step.APPROVAL);
    }


    private SimpleAuthPlan agreed() {
        return new SimpleAuthPlan(HOST, plan.apps(), plan.fields(), plan.submit(), null, null, List.of(new SimpleAuthPlan.Target("sig-term", "[필수] 개인정보 수집")));
    }


    @Test
    @DisplayName("요청한 뒤 카드를 다시 읽지 않은 채 5분이 지나도 켠 동의를 한 번 알리고, 받지 못했다고 하지 않고 갔는지 모른다고 한다")
    void tellsAgreedTermsWhenNeverChecked() {
        submitAgreed(agreed());
        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);

        auths.expire();
        auths.expire();

        verify(events).publishEvent(new SimpleAuthAgreed(key, List.of("[필수] 개인정보 수집"), List.of()));
        verify(events).publishEvent(new SimpleAuthUnconfirmed(key));
        assertThat(auths.known(OWNER, key)).get().satisfies(state -> {
            assertThat(state.step()).isEqualTo(Step.EXPIRED);
            assertThat(state.notice()).isEqualTo("unsure");
        });
        assertThat(auths.unconfirmedAt(OWNER, SITE)).as("묻지 않고 다시 보내지 않는다").isPresent();
        verify(judge, never()).judge(any(), any(), anyBoolean(), any(), any(), any());
    }


    @ParameterizedTest(name = "카드를 닫음={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("요청이 나갔는지 확인하지 못한 채 5분이 지난 뒤 카드를 읽거나 닫으면, 갔는지 모르는 것으로 두고 본인 정보를 저장하지 않는다")
    void keepsUnsureWhenMovedAfterExpiry(boolean close) {
        judged(SimpleAuthJudged.Outcome.UNKNOWN, "");
        submit(full());
        now = now.plus(Duration.ofMinutes(5)).plusSeconds(1);
        shows("바뀐 화면");

        if (close) {
            auths.end(key, true);
        } else {
            assertThat(view().notice()).isEqualTo("unsure");
        }

        verify(identities, never()).save(any(), any(), any(), any(), any());
        assertThat(auths.unconfirmedAt(OWNER, SITE)).as("묻지 않고 다시 보내지 않는다").isPresent();
        assertThat(released.get()).isEqualTo(1);
    }


    @Test
    @DisplayName("요청한 뒤 확인하기 전에 카드를 닫아도 켠 동의를 한 번 알린다")
    void tellsAgreedTermsWhenClosed() {
        submitAgreed(agreed());

        auths.end(key, false);

        verify(events).publishEvent(new SimpleAuthAgreed(key, List.of("[필수] 개인정보 수집"), List.of()));
        verify(events, never()).publishEvent(new SimpleAuthUnconfirmed(key));
    }


    @Test
    @DisplayName("화면으로 요청이 나간 것을 확인하며 알린 동의는 끝날 때 다시 알리지 않고, 거절된 요청의 동의는 알리지 않는다")
    void tellsAgreedTermsOnce() {
        SimpleAuthPlan agreed = agreed();
        submitAgreed(agreed);
        auths.view(browser(OWNER), key, SITE, agreed);
        now = now.plus(Duration.ofMinutes(6));
        auths.expire();
        verify(events).publishEvent(new SimpleAuthAgreed(key, List.of("[필수] 개인정보 수집"), List.of()));

        judged(SimpleAuthJudged.Outcome.REFUSED, "까닭");
        UUID refused = UUID.randomUUID();
        auths.submit(browser(OWNER), refused, SITE, agreed, STUCK, full(), null, 40L);
        auths.view(browser(OWNER), refused, SITE, agreed);
        auths.end(refused, true);
        verify(events, never()).publishEvent(new SimpleAuthAgreed(refused, List.of("[필수] 개인정보 수집"), List.of()));
    }


    @Test
    @DisplayName("켤 동의가 없고 켜진 채 보낸 라디오만 있어도 그 칸을 한 번 알리고, 받아들였지만 켜지지 않은 라디오는 알리지 않으며, 긴 이름은 고른 값을 남기고 자른다")
    void tellsKeptRadiosWithoutTerms() {
        SimpleAuthPlan.Radio gender = new SimpleAuthPlan.Radio("r0123456789ab", "성별 남 여 → 여");
        List<SimpleAuthPlan.Radio> kept = new ArrayList<>(List.of(gender));
        SimpleAuthPlan radios = plan.withRadios(List.of(gender, new SimpleAuthPlan.Radio("r999999999999", "내외국인 → 내국인")));
        when(screens.request(eq(browser(OWNER)), any(), eq(radios), anyString(), any()))
            .thenAnswer(call -> Optional.of(new SimpleAuthRequested(1001, "https://" + HOST + "/simple", "F1", false).withKeptRadios(kept)));
        auths.submit(browser(OWNER), key, SITE, radios, STUCK, full(), null, 40L);

        auths.view(browser(OWNER), key, SITE, radios);
        now = now.plus(Duration.ofMinutes(6));
        auths.expire();
        verify(events).publishEvent(new SimpleAuthAgreed(key, List.of(), List.of("성별 남 여 → 여")));

        UUID unchecked = UUID.randomUUID();
        auths.submit(browser(OWNER), unchecked, SITE, radios, STUCK, full(), null, 40L);
        auths.end(unchecked, false);
        verify(events).publishEvent(new SimpleAuthAgreed(unchecked, List.of(), List.of("성별 남 여 → 여")));

        kept.set(0, new SimpleAuthPlan.Radio("r0123456789ab", "가".repeat(110) + " [선택]" + "나".repeat(20) + " → 여"));
        UUID longName = UUID.randomUUID();
        auths.submit(browser(OWNER), longName, SITE, radios, STUCK, full(), null, 40L);
        auths.end(longName, false);
        verify(events).publishEvent(new SimpleAuthAgreed(longName, List.of(), List.of("가".repeat(110) + " [선택]" + "나".repeat(5) + " → 여")));
    }


    @Test
    @DisplayName("켠 동의의 이름을 화면에서 읽지 못했어도 알림을 빠뜨리지 않고 이름 없는 칸이라고 적는다")
    void tellsNamelessTerm() {
        submitAgreed(new SimpleAuthPlan(HOST, plan.apps(), plan.fields(), plan.submit(), null, null, List.of(new SimpleAuthPlan.Target("sig-term", ""))));

        auths.end(key, false);

        verify(events).publishEvent(new SimpleAuthAgreed(key, List.of("이름 없는 칸"), List.of()));
    }
}
