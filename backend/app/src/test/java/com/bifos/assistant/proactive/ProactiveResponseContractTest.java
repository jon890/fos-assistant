package com.bifos.assistant.proactive;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.attention.application.AttentionControlService;
import com.bifos.assistant.attention.application.AttentionService;
import com.bifos.assistant.attention.application.dto.AttentionCard;
import com.bifos.assistant.attention.application.dto.AttentionChannel;
import com.bifos.assistant.attention.application.dto.AttentionConfidence;
import com.bifos.assistant.attention.application.dto.AttentionItem;
import com.bifos.assistant.attention.application.dto.AttentionSourceRef;
import com.bifos.assistant.attention.application.dto.AttentionView;
import com.bifos.assistant.attention.application.dto.AttentionWhy;
import com.bifos.assistant.attention.application.dto.CardStatus;
import com.bifos.assistant.attention.domain.type.AttentionLevel;
import com.bifos.assistant.attention.domain.type.AttentionTrigger;
import com.bifos.assistant.attention.domain.type.CardKey;
import com.bifos.assistant.attention.presentation.AttentionController;
import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.turn.application.dto.PendingQueue;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpPatch;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.presentation.FollowUpController;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.task.application.BriefingResume;
import com.bifos.assistant.task.application.ProactiveScheduleService;
import com.bifos.assistant.task.application.dto.ProactiveSchedule;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.application.dto.ResumeOutcome;
import com.bifos.assistant.task.presentation.BriefingResumeController;
import com.bifos.assistant.task.presentation.ProactiveScheduleController;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ProactiveResponseContractTest {

    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");
    private static final String SCHEDULE_PATH = "/api/v1/agents/{code}/proactive-check/schedule";
    private static final CurrentUser USER = new CurrentUser(1L, "user@example.com", "사용자", 1L, UserRole.MEMBER);

    private final AttentionService attention = mock(AttentionService.class);
    private final FollowUpService followUps = mock(FollowUpService.class);
    private final ProactiveScheduleService schedules = mock(ProactiveScheduleService.class);
    private final BriefingResume resumes = mock(BriefingResume.class);
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(USER);
        mvc = MockMvcBuilders.standaloneSetup(
            new AttentionController(attention, mock(AttentionControlService.class), currentUser),
            new FollowUpController(followUps, mock(FollowUpConfirmCards.class), currentUser),
            new ProactiveScheduleController(currentUser, schedules),
            new BriefingResumeController(currentUser, resumes, mock(ConversationPublicIdLookup.class)))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("proactive"))
            .build();
    }


    @Test
    @DisplayName("지금 화면은 출처 시각과 관련 기록이 없는 항목도 카드와 건수 응답의 계약에 맞게 돌려준다")
    void attentionViewIncludesNullableReferences() throws Exception {
        AttentionTrigger trigger = AttentionTrigger.CONVERSATION_RECENT;
        var why = new AttentionWhy(trigger, List.of(), AttentionConfidence.CONTROL_PLANE,
            List.of(new AttentionSourceRef("conversation", "1", null)));
        var item = new AttentionItem("conversation:1", "최근 대화", AttentionLevel.LATER, AttentionChannel.IN_APP, trigger,
            "최근 대화", UUID.randomUUID(), null, NOW, why, null, null, null, null);
        var card = new AttentionCard(CardKey.CONTINUE, CardStatus.OK, 0, 0, List.of(item));
        when(attention.view(USER)).thenReturn(new AttentionView(NOW, 0, List.of(card)));

        mvc.perform(get("/api/v1/attention")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/attention/summary")).andExpect(status().isOk());
    }


    @Test
    @DisplayName("할 일 목록과 기한을 지운 수정 응답은 기한과 연결 대화가 null 이어도 계약에 맞는다")
    void followUpResponsesIncludeNullableDates() throws Exception {
        UUID id = UUID.randomUUID();
        var snapshot = new FollowUpSnapshot(id, null, null, "장보기", null, false, FollowUpStatus.OPEN, false,
            null, NOW, NOW, null, null, false);
        when(followUps.list(USER)).thenReturn(List.of(snapshot));
        when(followUps.update(USER, id, new FollowUpPatch(null, true, null, null))).thenReturn(snapshot);

        mvc.perform(get("/api/v1/follow-ups")).andExpect(status().isOk());
        mvc.perform(patch("/api/v1/follow-ups/{id}", id)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"dueAt\":null}"))
            .andExpect(status().isOk());
    }


    @Test
    @DisplayName("매일 깨우기 조회는 첫 이력이 없을 때, 저장은 살펴보기가 도는 중일 때 계약에 맞는다")
    void scheduleResponsesIncludeLastCheckWhenAvailable() throws Exception {
        var disabled = new ProactiveSchedule(false, "08:00", null, null, true, List.of());
        var running = new ProactiveSchedule.LastCheck(CheckStatus.RUNNING, null, null, null, NOW, null);
        var enabled = new ProactiveSchedule(true, "08:00", NOW.plusSeconds(3600), running, true, List.of());
        when(schedules.get(USER, "assistant")).thenReturn(disabled);
        when(schedules.update(USER, "assistant", true, "08:00", null)).thenReturn(enabled);

        mvc.perform(get(SCHEDULE_PATH, "assistant")).andExpect(status().isOk());
        mvc.perform(put(SCHEDULE_PATH, "assistant")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":true,\"time\":\"08:00\"}"))
            .andExpect(status().isOk());
    }


    @Test
    @DisplayName("브리핑에서 다시 시킨 응답은 카드 없이 대기 줄과 그 안의 메시지를 계약대로 돌려준다")
    void resumedBriefingIncludesPendingMessages() throws Exception {
        var message = new PendingMessage(1L, "멈춘 작업을 이어 해 줘", NOW);
        when(resumes.resume(USER, 1L, "r1"))
            .thenReturn(new ResumeAnswer(ResumeOutcome.RESUMED, null, new PendingQueue(false, List.of(message), message)));

        mvc.perform(post("/api/v1/briefing/resume")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"messageId\":1,\"itemId\":\"r1\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.queue.added.id").value(1))
            .andExpect(jsonPath("$.target").doesNotExist());
    }
}
