package com.bifos.assistant.admin.usage;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.admin.usage.presentation.ResponseTimeAdminController;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeBundles;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeBundle;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeKindBundles;
import com.bifos.assistant.usage.responsetime.application.dto.Percentiles;
import com.bifos.assistant.usage.responsetime.application.dto.RoundTripSummary;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 응답 시간 묶음 경로의 권한, 요청자 범위, 응답 모양을 HTTP 경계에서 본다(응답 시간 추이 스펙 REQ1, REQ13). */
class ResponseTimeAdminControllerTest {

    private static final CurrentUser MEMBER = new CurrentUser(1L, "kid@example.com", "아이", 10L, UserRole.MEMBER);
    private static final CurrentUser ADMIN = new CurrentUser(2L, "dad@example.com", "아빠", 10L, UserRole.ADMIN);
    private static final CurrentUser OTHER_ADMIN = new CurrentUser(3L, "mom@example.com", "엄마", 10L, UserRole.ADMIN);

    private final ResponseTimeBundles bundles = mock(ResponseTimeBundles.class);
    private final ModelSettingStore settings = mock(ModelSettingStore.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ResponseTimeAdminController(new CurrentUserProvider(), bundles, settings))
        .setControllerAdvice(new GlobalExceptionHandler())
        .alwaysExpect(matchesContract("admin"))
        .build();


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }


    @Test
    @DisplayName("MEMBER 역할은 403 이고 묶음을 읽지 않는다")
    void forbidsMember() throws Exception {
        signIn(MEMBER);

        mvc.perform(get("/api/v1/admin/usage/response-times")).andExpect(status().isForbidden());

        verifyNoInteractions(bundles);
    }


    @Test
    @DisplayName("관리자마다 자기 사용자 번호로만 읽고, 채운 단계와 묶음 지표가 계약 모양으로 나온다")
    void readsOwnRunsOnly() throws Exception {
        when(settings.read(10L)).thenReturn(setting());
        when(bundles.view(any(), any(), any(), any())).thenReturn(List.of(kind()));

        signIn(ADMIN);
        mvc.perform(get("/api/v1/admin/usage/response-times").param("tier", "HIGH").param("kind", "TOOL").param("before", "4"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tier").value("HIGH"))
            .andExpect(jsonPath("$.tiers[0].tier").value("HIGH"))
            .andExpect(jsonPath("$.kinds[0].kind").value("TOOL"))
            .andExpect(jsonPath("$.kinds[0].awaitingResults").value(1))
            .andExpect(jsonPath("$.kinds[0].bundles[0].firstDisplay.medianMs").value(1500))
            .andExpect(jsonPath("$.kinds[0].bundles[0].roundTrips.cacheReadRatio").isEmpty())
            .andExpect(jsonPath("$.kinds[0].nextBefore").value(2));
        signIn(OTHER_ADMIN);
        mvc.perform(get("/api/v1/admin/usage/response-times"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tiers.length()").value(1));

        verify(bundles).view(eq(2L), eq("HIGH"), eq("TOOL"), eq(4));
        verify(bundles).view(eq(3L), isNull(), isNull(), isNull());
    }


    private static ModelSetting setting() {
        ModelSetting empty = ModelSetting.empty();
        return new ModelSetting(List.of(new ModelSetting.Stop(ModelTier.HIGH, "openai", "gpt", "high"), ModelSetting.Stop.empty(ModelTier.MEDIUM)),
            empty.defaultTier(), empty.hidden(), empty.sharedName(), empty.personal());
    }


    private static ResponseTimeKindBundles kind() {
        ResponseTimeBundle bundle = new ResponseTimeBundle(3, 5, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2), 1, 0,
            new Percentiles(1500L, 4000L, 5), new Percentiles(3000L, 9000L, 4), new Percentiles(8000L, 20000L, 3), 300L, 1, 18000L,
            new RoundTripSummary(3L, 4000L, 0, 0, 5, 0));
        return new ResponseTimeKindBundles("TOOL", 1, List.of(bundle), 2);
    }
}
