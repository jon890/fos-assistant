package com.bifos.assistant.proactive;

import static org.hamcrest.Matchers.nullValue;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.followup.application.service.FollowUpProgress;
import com.bifos.assistant.followup.domain.StartDetail;
import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.turn.application.dto.PendingQueue;
import com.bifos.assistant.followup.application.FollowUpChatStarts;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpStarts;
import com.bifos.assistant.followup.application.dto.FollowUpPatch;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.application.dto.FollowUpStart;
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
import java.util.Map;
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
    private final FollowUpService followUps = mock(FollowUpService.class);
    private final FollowUpStarts starts = mock(FollowUpStarts.class);
    private final FollowUpProgress progress = mock(FollowUpProgress.class);
    private final ProactiveScheduleService schedules = mock(ProactiveScheduleService.class);
    private final BriefingResume resumes = mock(BriefingResume.class);
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(USER);
        mvc = MockMvcBuilders.standaloneSetup(
            new FollowUpController(followUps, mock(FollowUpConfirmCards.class), starts, mock(FollowUpChatStarts.class), progress, currentUser),
            new ProactiveScheduleController(currentUser, schedules),
            new BriefingResumeController(currentUser, resumes, mock(ConversationPublicIdLookup.class)))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("proactive"))
            .build();
    }


    @Test
    @DisplayName("할 일 목록과 기한을 지운 수정 응답은 기한과 연결 대화가 null 이어도 계약에 맞는다")
    void followUpResponsesIncludeNullableDates() throws Exception {
        UUID id = UUID.randomUUID();
        var snapshot = new FollowUpSnapshot(id, null, null, "장보기", null, false, FollowUpStatus.OPEN, false,
            null, NOW, NOW, null, null, false, false, false, null, null);
        when(followUps.list(USER)).thenReturn(List.of(snapshot));
        when(followUps.update(USER, id, new FollowUpPatch(null, true, null, null))).thenReturn(snapshot);

        mvc.perform(get("/api/v1/follow-ups")).andExpect(status().isOk());
        mvc.perform(patch("/api/v1/follow-ups/{id}", id)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"dueAt\":null}"))
            .andExpect(status().isOk());
    }


    @Test
    @DisplayName("비서가 스스로 낸 제안의 까닭, 출처, 할 일과 시작 글이 계약에 맞는다")
    void proposalResponseMatchesContract() throws Exception {
        when(followUps.list(USER)).thenReturn(List.of(new FollowUpSnapshot(UUID.randomUUID(), null, null, "책 반납을 다시 알려 드릴까요?", null, false,
            FollowUpStatus.PROPOSED, true, 5L, NOW, null, null, null, false, false, false, "목요일 저녁 7시에 책 반납을 알려 줘",
            new StartDetail.Proposal("반납일이 금요일이에요.", "Gmail", "목요일 저녁 7시에 알림을 보내 드려요."))));

        mvc.perform(get("/api/v1/follow-ups")).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].startText").value("목요일 저녁 7시에 책 반납을 알려 줘"))
            .andExpect(jsonPath("$[0].proposal.reason").value("반납일이 금요일이에요."))
            .andExpect(jsonPath("$[0].proposal.source").value("Gmail"))
            .andExpect(jsonPath("$[0].proposal.offer").value("목요일 저녁 7시에 알림을 보내 드려요."));
    }


    @Test
    @DisplayName("시작 글이 있는 할 일 목록과 「지금 하기」 의 시작함, 이미 시작함 응답이 계약에 맞는다")
    void followUpStartResponsesMatchContract() throws Exception {
        UUID id = UUID.randomUUID();
        when(followUps.list(USER)).thenReturn(List.of(new FollowUpSnapshot(id, null, null, "명세서 확인", null, false, FollowUpStatus.OPEN,
            true, 5L, NOW, NOW, null, null, false, false, false, "이번 달 명세서를 정리해 줘", null)));
        when(starts.start(USER, id, false)).thenReturn(new FollowUpStart(true, id), new FollowUpStart(false, id));

        mvc.perform(get("/api/v1/follow-ups")).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].startText").value("이번 달 명세서를 정리해 줘"));
        mvc.perform(post("/api/v1/follow-ups/{id}/start", id)
            .contentType(MediaType.APPLICATION_JSON).content("{\"proposal\":false}")).andExpect(status().isOk())
            .andExpect(jsonPath("$.outcome").value("STARTED"));
        mvc.perform(post("/api/v1/follow-ups/{id}/start", id)
            .contentType(MediaType.APPLICATION_JSON).content("{\"proposal\":false}")).andExpect(status().isOk())
            .andExpect(jsonPath("$.outcome").value("ALREADY_STARTED"));
    }


    @Test
    @DisplayName("진행 중인 할 일은 그 일이 도는 대화를, 아니면 null 을 주고, 「다르게 하기」 와 「하지 않기」 응답도 계약에 맞는다")
    void runningAndRedirectResponsesMatchContract() throws Exception {
        UUID id = UUID.randomUUID();
        UUID room = UUID.randomUUID();
        var snapshot = new FollowUpSnapshot(id, null, null, "우유 사기", null, false, FollowUpStatus.OPEN, false,
            null, NOW, NOW, null, null, false, false, false, null, null);
        when(followUps.list(USER)).thenReturn(List.of(snapshot));
        when(followUps.drop(USER, id)).thenReturn(snapshot);
        when(progress.of(USER, List.of(id))).thenReturn(Map.of(id, room), Map.of());
        when(starts.redirect(USER, id, false, "두유로 바꿔 줘")).thenReturn(new FollowUpStart(true, room));

        mvc.perform(get("/api/v1/follow-ups")).andExpect(status().isOk()).andExpect(jsonPath("$[0].runningConversationId").value(room.toString()));
        mvc.perform(post("/api/v1/follow-ups/{id}/redirect", id)
            .contentType(MediaType.APPLICATION_JSON).content("{\"proposal\":false,\"direction\":\"두유로 바꿔 줘\"}")).andExpect(status().isOk())
            .andExpect(jsonPath("$.conversationId").value(room.toString()));
        mvc.perform(post("/api/v1/follow-ups/{id}/drop", id)).andExpect(status().isOk()).andExpect(jsonPath("$.runningConversationId").value(nullValue()));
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
