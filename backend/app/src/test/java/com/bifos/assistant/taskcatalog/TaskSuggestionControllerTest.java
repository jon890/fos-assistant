package com.bifos.assistant.taskcatalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.taskcatalog.application.SuggestionCards;
import com.bifos.assistant.taskcatalog.application.dto.SuggestionStart;
import com.bifos.assistant.taskcatalog.application.dto.SuggestionsView;
import com.bifos.assistant.taskcatalog.presentation.TaskSuggestionController;
import com.bifos.assistant.testsupport.ChatResponseContract;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 할 일 화면 추천 탭 "비서의 제안" 경로의 응답 모양과 번호 꼴 검사를 본다. 동작은 {@code TaskSuggestRunTest} 가 본다. 값은 합성이다. */
class TaskSuggestionControllerTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final SuggestionCards cards = mock(SuggestionCards.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final CurrentUser user = new CurrentUser(7L, "user@example.com", "사용자A", 1L, UserRole.MEMBER);
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        doReturn(user).when(currentUser).require();
        mvc = MockMvcBuilders.standaloneSetup(new TaskSuggestionController(currentUser, cards))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
    }


    @Test
    @DisplayName("상태 읽기는 state 와 카드의 번호, 제목, 설명, 근거 한 줄, 목표 글, 단계, 범주를 주고 근거 글과 읽은 곳 기록은 주지 않는다. 버전 1 카드에는 근거 한 줄 칸이 없다")
    void stateShape() throws Exception {
        doReturn(new SuggestionsView(SuggestionsView.State.READY, List.of(
            new SuggestedCard(ID, "서류 정리해 드릴게요", "마감이 다가와요. 서류가 필요해요. 정리할게요.", "마감이 다가와요", "서류가 필요해요", "정리할게요",
                "서류를 정리해 줘", List.of("확인", "정리"), "life", "knowledge:tax", List.of("memory:7"), "지식 문서", List.of(41L, 42L, 43L)),
            new SuggestedCard("1".repeat(32), "옛 카드", "마감이 다가온다", null, null, null, "서류를 정리해 줘", List.of("확인", "정리"), "life",
                "knowledge:old", List.of(), null, List.of()))))
                    .when(cards).state(user);

        String body = mvc.perform(get("/api/v1/task-catalog/suggestions")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode view = json.readTree(body);
        assertThat(view.path("state").asString()).isEqualTo("READY");
        JsonNode card = view.path("cards").get(0);
        assertThat(card.path("id").asString()).isEqualTo(ID);
        assertThat(card.path("steps")).hasSize(2);
        assertThat(card.path("category").asString()).isEqualTo("life");
        assertThat(card.has("basis")).as("근거 글은 응답에 없다").isFalse();
        assertThat(card.has("asks")).as("부탁의 메시지 번호는 응답에 없다").isFalse();
        assertThat(card.path("evidence").asString()).isEqualTo("마감이 다가와요");
        assertThat(card.has("why") || card.has("offer") || card.has("readIds") || card.has("readFrom")).as("세 칸 가운데 근거만, 읽은 곳 기록은 없다").isFalse();
        assertThat(view.path("cards").get(1).has("evidence")).as("버전 1 카드에는 근거 칸이 없다").isFalse();
    }


    @Test
    @DisplayName("시작은 목표 글과 단계, 근거 한 줄을 주고, 번호 꼴이 아니면 400 이고 서비스를 부르지 않는다")
    void startAndBadId() throws Exception {
        doReturn(new SuggestionStart("서류를 정리해 줘", List.of("확인", "정리"), "마감이 다가와요")).when(cards).start(user, ID);

        String body = mvc.perform(post("/api/v1/task-catalog/suggestions/" + ID + "/start")).andReturn().getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
        assertThat(json.readTree(body).path("goal").asString()).isEqualTo("서류를 정리해 줘");
        assertThat(json.readTree(body).path("evidence").asString()).isEqualTo("마감이 다가와요");

        SuggestionCards untouched = mock(SuggestionCards.class);
        MockMvc strict = MockMvcBuilders.standaloneSetup(new TaskSuggestionController(currentUser, untouched))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
        for (String bad : List.of("ABC", "0123456789ABCDEF0123456789ABCDEF")) {
            int status = strict.perform(post("/api/v1/task-catalog/suggestions/" + bad + "/hide")).andReturn().getResponse().getStatus();
            assertThat(status).as(bad).isEqualTo(400);
        }
        verifyNoInteractions(untouched);
    }


    @Test
    @DisplayName("숨기기는 본문 없이도 받고, 요청 키를 주면 그대로 넘긴다")
    void hideWithAndWithoutBody() throws Exception {
        int empty = mvc.perform(post("/api/v1/task-catalog/suggestions/" + ID + "/hide")).andReturn().getResponse().getStatus();
        int keyed = mvc.perform(post("/api/v1/task-catalog/suggestions/" + ID + "/hide")
            .contentType(MediaType.APPLICATION_JSON).content("{\"requestKey\":\"r-1\"}")).andReturn().getResponse().getStatus();

        assertThat(empty).isEqualTo(204);
        assertThat(keyed).isEqualTo(204);
        verify(cards).hide(user, ID, null);
        verify(cards).hide(user, ID, "r-1");
    }


    @Test
    @DisplayName("빼 달라고 하기는 본문 없이 204 이고 숨기기를 부르지 않는다. 번호 꼴이 아니면 400 이다")
    void excludeIsNotHide() throws Exception {
        int ok = mvc.perform(post("/api/v1/task-catalog/suggestions/" + ID + "/exclude")).andReturn().getResponse().getStatus();
        int bad = mvc.perform(post("/api/v1/task-catalog/suggestions/ABC/exclude")).andReturn().getResponse().getStatus();

        assertThat(ok).isEqualTo(204);
        assertThat(bad).isEqualTo(400);
        verify(cards).exclude(user, ID);
        verifyNoMoreInteractions(cards);
    }


    @Test
    @DisplayName("본 기록은 번호 목록만 받아 204 이고, 빈 목록이나 번호 꼴이 아닌 값, 20개를 넘는 목록은 400 이며 서비스를 부르지 않는다")
    void shownTakesOnlyIds() throws Exception {
        String other = "f".repeat(32);

        assertThat(shown("{\"ids\":[\"" + ID + "\",\"" + other + "\"]}")).isEqualTo(204);
        verify(cards).seen(user, List.of(ID, other));

        String many = String.join(",", Collections.nCopies(21, "\"" + ID + "\""));
        for (String bad : List.of("{}", "{\"ids\":[]}", "{\"ids\":[null]}", "{\"ids\":[\"ABC\"]}", "{\"ids\":[" + many + "]}")) {
            assertThat(shown(bad)).as(bad).isEqualTo(400);
        }
        verifyNoMoreInteractions(cards);
    }


    private int shown(String body) throws Exception {
        return mvc.perform(post("/api/v1/task-catalog/suggestions/shown").contentType(MediaType.APPLICATION_JSON).content(body))
            .andReturn().getResponse().getStatus();
    }
}
