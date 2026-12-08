package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.chat.conversation.application.MessagePages;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.turn.presentation.MessageHistoryViews;
import com.bifos.assistant.admin.model.presentation.GroupModelTierController;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.delivery.application.AutoTurnNoticeStatuses;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.admin.model.application.GroupModelSettingService;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.turn.presentation.ChatController;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 잘못된 요청은 서비스에 닿기 전에 같은 4xx 응답으로 거절한다. */
class ModelTierRequestValidationTest {

    private final ChatService chat = mock(ChatService.class);
    private final ModelTierService tiers = mock(ModelTierService.class);
    private final GroupModelSettingService groupSettings = mock(GroupModelSettingService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ChatController(
        chat, null, null, null, null, tiers, List.of(), mock(ConversationEntry.class), new MessageHistoryViews(chat, null, mock(SourceReadSummaries.class), new AutoTurnNoticeStatuses(List.of()), mock(GeneratedImageService.class), mock(ArtifactPutFiles.class), mock(NotificationService.class), mock(ResultDeliveryRecorder.class), mock(MessagePages.class))),
        new GroupModelTierController(null, groupSettings))
        .setControllerAdvice(new GlobalExceptionHandler())
        .alwaysExpect(ChatResponseContract.matches())
        .build();


    @Test
    @DisplayName("그룹 단계 배열이 없거나 null이고 원소가 null인 요청은 400이다")
    void rejectsMissingNullOrNullEntryTierDefinitions() throws Exception {
        for (String body : new String[] {"{}", "{\"tiers\":null}", "{\"tiers\":[null]}"}) {
            mvc.perform(put("/api/v1/chat/model-tiers/group")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verifyNoInteractions(chat, tiers, groupSettings);
    }


    @Test
    @DisplayName("대화 단계 선택 모드가 없으면 내부 상속값을 저장하지 않고 400이다")
    void rejectsMissingSelectionMode() throws Exception {
        mvc.perform(put("/api/v1/chat/conversations/{id}/model-tier", UUID.randomUUID())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"tier\":\"INSTANT\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(chat, tiers, groupSettings);
    }


    @Test
    @DisplayName("지난 단계 이름(FAST, BALANCED, DEEP)으로 온 요청은 새 칸으로 바꾸지 않고 400 으로 거절한다")
    void rejectsLegacyTierNames() throws Exception {
        for (String legacy : new String[] {"FAST", "BALANCED", "DEEP"}) {
            mvc.perform(put("/api/v1/chat/conversations/{id}/model-tier", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"TIER\",\"tier\":\"" + legacy + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
            mvc.perform(put("/api/v1/chat/model-tiers/group")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tiers\":[{\"tier\":\"" + legacy + "\"}],\"defaultTier\":null}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verifyNoInteractions(chat, tiers, groupSettings);
    }


    @Test
    @DisplayName("대화에 DEFAULT 나 CUSTOM 선택을 저장하라는 요청은 400 으로 거절한다")
    void rejectsDefaultAndCustomSelectionMode() throws Exception {
        for (String body : new String[] {
            "{\"mode\":\"DEFAULT\"}",
            "{\"mode\":\"DEFAULT\",\"tier\":null}",
            "{\"mode\":\"CUSTOM\"}",
            "{\"mode\":\"CUSTOM\",\"provider\":\"example-provider\",\"model\":\"example-model\",\"reasoningEffort\":\"high\"}"}) {
            mvc.perform(put("/api/v1/chat/conversations/{id}/model-tier", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        verifyNoInteractions(chat, tiers, groupSettings);
    }


    @Test
    @DisplayName("provider 와 모델, effort 를 직접 저장하던 경로와 사용자 기본 칸만 저장하던 경로는 없다")
    void directModelAndDefaultTierPathsAreGone() throws Exception {
        mvc.perform(put("/api/v1/chat/conversations/{id}/model", UUID.randomUUID())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"provider\":\"example-provider\",\"model\":\"example-model\",\"reasoningEffort\":\"high\"}"))
            .andExpect(status().is4xxClientError());
        mvc.perform(put("/api/v1/chat/model-tiers/default")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"tier\":\"HIGH\"}"))
            .andExpect(status().is4xxClientError());
        mvc.perform(get("/api/v1/chat/model-options").param("agentCode", "dad"))
            .andExpect(status().is4xxClientError());
        verifyNoInteractions(chat, tiers, groupSettings);
    }
}
