package com.bifos.assistant.finishedwork;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.finishedwork.application.service.FinishedWorkService;
import com.bifos.assistant.shared.contract.common.ChatPlace;
import com.bifos.assistant.shared.contract.chat.FinishedDetail;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.shared.contract.chat.FinishedKindView;
import com.bifos.assistant.shared.contract.chat.FinishedStateView;
import com.bifos.assistant.shared.contract.chat.FinishedWorkView;
import com.bifos.assistant.shared.contract.common.AgentLabelView;
import com.bifos.assistant.finishedwork.presentation.FinishedWorkController;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.contract.common.MessageFile;
import com.bifos.assistant.shared.contract.common.MessageFileType;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class FinishedWorkControllerTest {
    private static final CurrentUser MEMBER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final UUID ROOM = UUID.fromString("019a0000-0000-7000-8000-000000000001");

    private final FinishedWorkService service = mock(FinishedWorkService.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new FinishedWorkController(service, currentUser))
        .setControllerAdvice(new GlobalExceptionHandler())
        .alwaysExpect(matchesContract("chat"))
        .build();


    @Test
    @DisplayName("웹 토큰의 사용자로 읽고 약속한 칸과 날짜 꼴을 낸다")
    void returnsContractFields() throws Exception {
        when(currentUser.require()).thenReturn(MEMBER);
        when(service.list(MEMBER, null)).thenReturn(new FinishedWorkView(LocalDate.parse("2026-12-04"), LocalDate.parse("2026-11-28"),
            LocalDate.parse("2026-12-04"), true, List.of(
                new FinishedItem("task:42", FinishedKindView.TASK, FinishedStateView.DONE, Instant.parse("2026-12-04T01:00:00Z"),
                    LocalDate.parse("2026-12-04"), null, new AgentLabelView("shop", "쇼핑 도우미", null, null),
                    new FinishedDetail("찾았어요.", null, null, null, null, null, List.of(), List.of()), new ChatPlace(ROOM, 41L, null, "task:42"),
                    List.of(new MessageFile(4294967297L, null, "", MessageFileType.FILE, true))))));

        mvc.perform(get("/api/v1/finished-work"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.today").value("2026-12-04"))
            .andExpect(jsonPath("$.from").value("2026-11-28"))
            .andExpect(jsonPath("$.to").value("2026-12-04"))
            .andExpect(jsonPath("$.earlier").value(true))
            .andExpect(jsonPath("$.items[0].key").value("task:42"))
            .andExpect(jsonPath("$.items[0].kind").value("TASK"))
            .andExpect(jsonPath("$.items[0].state").value("DONE"))
            .andExpect(jsonPath("$.items[0].finishedAt").exists())
            .andExpect(jsonPath("$.items[0].day").value("2026-12-04"))
            .andExpect(jsonPath("$.items[0].agent.name").value("쇼핑 도우미"))
            .andExpect(jsonPath("$.items[0].detail.result").value("찾았어요."))
            .andExpect(jsonPath("$.items[0].chat.conversationId").value(ROOM.toString()))
            .andExpect(jsonPath("$.items[0].chat.executionId").value(41))
            .andExpect(jsonPath("$.items[0].files[0].id").value(4294967297L))
            .andExpect(jsonPath("$.items[0].files[0].title").hasJsonPath())
            .andExpect(jsonPath("$.items[0].files[0].title").isEmpty())
            .andExpect(jsonPath("$.items[0].files[0].type").value("FILE"))
            .andExpect(jsonPath("$.items[0].files[0].deleted").value(true))
            .andExpect(jsonPath("$.items[0].chat.card").value("task:42"));
        verify(service).list(MEMBER, null);
    }


    @Test
    @DisplayName("before 는 YYYY-MM-DD 날짜로 서비스에 넘기고, 날짜 꼴이 아니면 400 이다")
    void passesBeforeDate() throws Exception {
        when(currentUser.require()).thenReturn(MEMBER);
        when(service.list(MEMBER, LocalDate.parse("2026-12-01"))).thenReturn(new FinishedWorkView(LocalDate.parse("2026-12-04"),
            LocalDate.parse("2026-11-24"), LocalDate.parse("2026-11-30"), false, List.of()));

        mvc.perform(get("/api/v1/finished-work").param("before", "2026-12-01"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.from").value("2026-11-24"))
            .andExpect(jsonPath("$.to").value("2026-11-30"))
            .andExpect(jsonPath("$.earlier").value(false));
        mvc.perform(get("/api/v1/finished-work").param("before", "12월 1일"))
            .andExpect(status().isBadRequest());
    }
}
