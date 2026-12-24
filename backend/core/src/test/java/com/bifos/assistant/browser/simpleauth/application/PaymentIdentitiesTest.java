package com.bifos.assistant.browser.simpleauth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.simpleauth.application.dto.PaymentDocument;
import com.bifos.assistant.browser.simpleauth.application.dto.PaymentIdentityReady;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.login.application.dto.PaymentIdentityOutcome;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityOpened;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 값은 모두 지어낸 것이다. */
@DisplayName("결제 창에 넣는 본인 정보")
class PaymentIdentitiesTest {

    private static final Long USER = 7L;
    private static final BrowserKey BROWSER = BrowserKeys.browser(USER);
    private static final Long RUN = 99L;
    private static final String SITE = "example.com";
    private static final Instant SINCE = Instant.parse("2026-12-10T00:00:00Z");
    private final SavedIdentities identities = mock(SavedIdentities.class);
    private final SimpleAuthScreens screens = mock(SimpleAuthScreens.class);
    private final SavedLoginWorkLogs workLogs = mock(SavedLoginWorkLogs.class);
    private final PaymentIdentities payment = new PaymentIdentities(identities, screens, workLogs);


    private static SimpleAuthValues values(String... pairs) {
        Map<String, byte[]> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put(pairs[i], pairs[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return new SimpleAuthValues(values);
    }


    private void saved(String... pairs) {
        when(identities.storable(USER, SITE)).thenReturn(true);
        when(identities.target(USER, SITE)).thenReturn(Optional.empty());
        when(identities.open(USER, RUN, SITE)).thenAnswer(ignored -> Optional.of(new SavedIdentityOpened(values(pairs), 5L)));
    }


    @Test
    @DisplayName("휴대폰 번호와 생년월일 여덟 자리가 모두 저장돼 있을 때만 준비됐다고 하고, 저장을 끈 사이트면 쓸 수 없다고 한다")
    void readyOnlyWithBothValues() {
        saved("phone", "010-0000-1234", "birth", "1990-01-01");
        assertThat(payment.check(USER, RUN, SITE)).isEqualTo(PaymentIdentityReady.READY);
        saved("phone", "01000001234", "birth", "900101");
        assertThat(payment.check(USER, RUN, SITE)).isEqualTo(PaymentIdentityReady.MISSING);
        saved("name", "가짜이름");
        assertThat(payment.check(USER, RUN, SITE)).isEqualTo(PaymentIdentityReady.MISSING);
        when(identities.storable(USER, SITE)).thenReturn(false);
        assertThat(payment.check(USER, RUN, SITE)).isEqualTo(PaymentIdentityReady.UNAVAILABLE);
    }


    @Test
    @DisplayName("화면이 여섯 자리 생년월일을 물으면 앞 두 자리를 빼고 숫자만 넣으며, 화면이 묻지 않은 값은 꺼내 주지 않는다")
    void givesOnlyAskedDigits() {
        saved("phone", "010-0000-1234", "birth", "19900101", "name", "가짜이름");
        when(identities.reserveAttempt(eq(USER), eq(SITE), anyInt())).thenReturn(true);
        when(workLogs.agreeing(USER, RUN, SITE, List.of("[필수] 결제 이용약관"))).thenReturn(List.of(6L));
        var given = new ArrayList<String>();
        when(screens.requestPayment(eq(BROWSER), eq("PAY"), eq("2"), eq(SINCE), any(), any(), any(), any())).thenAnswer(call -> {
            Consumer<List<String>> agreeing = call.getArgument(6);
            agreeing.accept(List.of("[필수] 결제 이용약관"));
            Supplier<Optional<SimpleAuthValues>> opening = call.getArgument(7);
            var values = opening.get().orElseThrow();
            values.fields().forEach(field -> given.add(field + "=" + new String(values.get(field).orElseThrow(), StandardCharsets.UTF_8)));
            return PaymentIdentityOutcome.REQUESTED;
        });

        var outcome = payment.request(BROWSER, RUN, SITE, new PaymentDocument("PAY", "2", SINCE), List.of(new SimpleAuthRequest.Field("e1", "phone"), new SimpleAuthRequest.Field("e2", "birth6")),
            List.of("e4"), "e3");

        assertThat(outcome).isEqualTo(PaymentIdentityOutcome.REQUESTED);
        verify(screens).requestPayment(eq(BROWSER), eq("PAY"), eq("2"), eq(SINCE), any(), eq(List.of("e4")), any(), any());
        assertThat(given).containsExactlyInAnyOrder("phone=01000001234", "birth=900101");
        verify(identities).record(USER, SITE, SavedLoginEvent.USED, null);
        verify(workLogs).finished(5L, WorkLogResult.DONE);
        verify(workLogs).finished(6L, WorkLogResult.DONE);
    }


    @Test
    @DisplayName("한 시간 상한에 닿으면 값을 주지 않고 실패로 기록하며, 같은 종류의 칸을 두 번 적으면 화면을 건드리지 않는다")
    void stopsAtLimitAndRejectsDuplicateFields() {
        saved("phone", "01000001234", "birth", "19900101");
        when(identities.reserveAttempt(eq(USER), eq(SITE), anyInt())).thenReturn(false);
        when(screens.requestPayment(eq(BROWSER), eq("PAY"), eq("2"), eq(SINCE), any(), any(), any(), any())).thenAnswer(call -> {
            Supplier<Optional<SimpleAuthValues>> opening = call.getArgument(7);
            return opening.get().isEmpty() ? PaymentIdentityOutcome.NO_IDENTITY : PaymentIdentityOutcome.REQUESTED;
        });

        assertThat(payment.request(BROWSER, RUN, SITE, new PaymentDocument("PAY", "2", SINCE), List.of(new SimpleAuthRequest.Field("e1", "phone")),
            List.of("e4"), "e3")).isEqualTo(PaymentIdentityOutcome.NO_IDENTITY);
        verify(identities).record(USER, SITE, SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);

        assertThat(payment.request(BROWSER, RUN, SITE, new PaymentDocument("OTHER", "2", SINCE), List.of(new SimpleAuthRequest.Field("e1", "birth6"), new SimpleAuthRequest.Field("e2", "birth8")),
            List.of("e4"), "e3"))
                .isEqualTo(PaymentIdentityOutcome.INVALID);
        verify(screens, never()).requestPayment(eq(BROWSER), eq("OTHER"), any(), any(), any(), any(), any(), any());
    }
}
