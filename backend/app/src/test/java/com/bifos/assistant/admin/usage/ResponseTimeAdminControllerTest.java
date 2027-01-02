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
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.responsetime.application.ExecutionResponseTimes;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeBundles;
import com.bifos.assistant.usage.responsetime.application.dto.ExecutionResponseTime;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeBundle;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeKindBundles;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeMetric;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeRoundTrips;
import com.bifos.assistant.usage.responsetime.domain.SentInstructions;
import java.time.Instant;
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
    private final ExecutionResponseTimes executionResponseTimes = mock(ExecutionResponseTimes.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
        new ResponseTimeAdminController(new CurrentUserProvider(), bundles, settings, executionResponseTimes))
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
        when(settings.read()).thenReturn(setting());
        when(bundles.view(any(), any(), any(), any())).thenReturn(List.of(kind()));

        signIn(ADMIN);
        mvc.perform(get("/api/v1/admin/usage/response-times").param("tier", "HIGH").param("kind", "TOOL").param("before", "4"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tier").value("HIGH"))
            .andExpect(jsonPath("$.tiers[0].tier").value("HIGH"))
            .andExpect(jsonPath("$.kinds[0].kind").value("TOOL"))
            .andExpect(jsonPath("$.kinds[0].awaitingResults").value(1))
            .andExpect(jsonPath("$.kinds[0].bundles[0].firstDisplay.medianMs").value(1500))
            .andExpect(jsonPath("$.kinds[0].bundles[0].firstAnswer.medianMs").value(3000))
            .andExpect(jsonPath("$.kinds[0].bundles[0].completed.medianMs").value(8000))
            .andExpect(jsonPath("$.kinds[0].bundles[0].roundTrips.cacheReadRatio").isEmpty())
            .andExpect(jsonPath("$.kinds[0].nextBefore").value(2));
        signIn(OTHER_ADMIN);
        mvc.perform(get("/api/v1/admin/usage/response-times"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tiers.length()").value(1));

        verify(bundles).view(eq(2L), eq("HIGH"), eq("TOOL"), eq(4));
        verify(bundles).view(eq(3L), isNull(), isNull(), isNull());
    }


    @Test
    @DisplayName("실행 상세의 응답 시간은 MEMBER 역할에게 403 이고 읽지 않는다")
    void forbidsMemberDetail() throws Exception {
        signIn(MEMBER);

        mvc.perform(get("/api/v1/admin/usage/executions/{id}/response-time", 7)).andExpect(status().isForbidden());

        verifyNoInteractions(executionResponseTimes);
    }


    @Test
    @DisplayName("실행 상세의 응답 시간은 관리자 자신을 주인으로 읽고 비어 있는 칸까지 계약 모양으로 나온다")
    void readsOwnExecutionDetail() throws Exception {
        Instant at = Instant.parse("2026-12-10T01:00:00Z");
        when(executionResponseTimes.of(2L, 7L)).thenReturn(new ExecutionResponseTime(7L, true,
            new ExecutionResponseTime.PrepTimes(0, 7L, 10, 20, 30, 5, 35, 100),
            List.of(new ExecutionResponseTime.Session("fos-root", false, false, null, List.of(
                new ExecutionResponseTime.Call(1, 1, at, 900L, 200L, 10L, 6L, null, 0L, 1, at),
                new ExecutionResponseTime.Call(1, 2, at, null, null, null, null, 0L, null, null, null)))),
            new ExecutionResponseTime.ToolTime(400, 1), new SentInstructions("a".repeat(32), 12, List.of(new SentInstructions.Section("MEMORY", 12)))));
        when(executionResponseTimes.of(2L, 8L)).thenReturn(new ExecutionResponseTime(8L, false, null, List.of(),
            new ExecutionResponseTime.ToolTime(0, 0), null));
        when(executionResponseTimes.of(2L, 9L)).thenThrow(new ApiException(ErrorCode.EXECUTION_NOT_FOUND, "no such execution"));

        signIn(ADMIN);
        mvc.perform(get("/api/v1/admin/usage/executions/{id}/response-time", 7))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.preparation.totalMs").value(100))
            .andExpect(jsonPath("$.preparation.summaryMs").value(7))
            .andExpect(jsonPath("$.tools.totalMs").value(400))
            .andExpect(jsonPath("$.tools.unknownCalls").value(1))
            .andExpect(jsonPath("$.instructions.chars").value(12))
            .andExpect(jsonPath("$.instructions.sections[0].key").value("MEMORY"))
            .andExpect(jsonPath("$.sessions[0].calls[0].reasoningTokens").value(6))
            .andExpect(jsonPath("$.sessions[0].calls[0].cacheWriteTokens").value(0))
            .andExpect(jsonPath("$.sessions[0].calls[0].describeCalls").value(1))
            .andExpect(jsonPath("$.sessions[0].expectedCalls").isEmpty())
            .andExpect(jsonPath("$.sessions[0].calls[0].cacheReadTokens").isEmpty())
            .andExpect(jsonPath("$.sessions[0].calls[1].cacheReadTokens").value(0));
        mvc.perform(get("/api/v1/admin/usage/executions/{id}/response-time", 8))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.measured").value(false))
            .andExpect(jsonPath("$.preparation").isEmpty())
            .andExpect(jsonPath("$.instructions").isEmpty());
        mvc.perform(get("/api/v1/admin/usage/executions/{id}/response-time", 9)).andExpect(status().isNotFound());
    }


    private static ModelSetting setting() {
        ModelSetting empty = ModelSetting.empty();
        return new ModelSetting(List.of(new ModelSetting.Stop(ModelTier.HIGH, "openai", "gpt", "high"), ModelSetting.Stop.empty(ModelTier.MEDIUM)),
            empty.defaultTier(), empty.hidden(), empty.sharedName(), empty.personal());
    }


    private static ResponseTimeKindBundles kind() {
        ResponseTimeBundle bundle = new ResponseTimeBundle(3, 5, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2), 1, 0,
            new ResponseTimeMetric(1500L, 4000L, 5), new ResponseTimeMetric(3000L, 9000L, 4), new ResponseTimeMetric(8000L, 20000L, 3), 300L, 1, 18000L,
            new ResponseTimeRoundTrips(3L, 4000L, null, 5, 0, 1200L, 0, 2));
        return new ResponseTimeKindBundles("TOOL", 1, List.of(bundle), 2);
    }
}
