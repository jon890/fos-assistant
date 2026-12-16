package com.bifos.assistant.chat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.photo.presentation.AnswerPhotoController;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 답 사진 경로가 내 대화의 그 답에 적힌 주소만 받고, 보이는 기간이 지난 답은 받지 않는지 HTTP 경계에서 본다(docs/features/chat/result-photo/spec.md).
 *
 * <p>검사 설정은 링크 사진 받기의 금지 목록이 비어 모든 링크를 막는다. 그래서 바깥 요청 없이 「받지 못함」 까지 본다.
 */
@BackendIntegrationTest
class AnswerPhotoApiTest {
    private static final long GROUP = 4473L;
    private static final String TITLE = "답 사진 검사";
    private static final String PHOTO = "https://img.example.com/a.jpg?w=1&h=2";
    private static final String ANSWER = """
        두 가지 찾았어요.

        <result title="청소기 후보">
        <item image="https://img.example.com/a.jpg?w=1&amp;h=2" value="199,000원">청소기 A</item>
        <item value="149,000원">청소기 B</item>
        </result>
        """;

    @Autowired
    AnswerPhotoController controller;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mvc;
    private CurrentUser owner;
    private CurrentUser other;
    private Conversation conversation;


    @BeforeEach
    void setUp() {
        clean();
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches()).build();
        String code = "answer-photo-" + UUID.randomUUID().toString().substring(0, 8);
        AppUser ownerRow = users.save(AppUser.of(code + "-owner@example.com", "아빠", GROUP, UserRole.MEMBER));
        AppUser otherRow = users.save(AppUser.of(code + "-other@example.com", "엄마", GROUP, UserRole.MEMBER));
        owner = current(ownerRow);
        other = current(otherRow);
        Agent agent = primaries.make(ownerRow, agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, ownerRow.id())));
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), Instant.now()));
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        clean();
    }


    @Test
    @DisplayName("답에 적힌 사진 주소는 받기를 시도하고, 받지 못하면 422 ANSWER_PHOTO_UNAVAILABLE 이다")
    void triesWrittenPhoto() throws Exception {
        ChatMessage answer = messages.save(ChatMessage.fromAssistant(conversation.id(), ANSWER, null, Instant.now()));
        signIn(owner);

        mvc.perform(get(path(answer)).param("url", PHOTO))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.code").value("ANSWER_PHOTO_UNAVAILABLE"));
    }


    @Test
    @DisplayName("답에 없는 주소, 사진 칸이 없는 항목, 사용자 메시지는 404 ANSWER_PHOTO_UNKNOWN 이다")
    void rejectsUnwrittenPhoto() throws Exception {
        ChatMessage answer = messages.save(ChatMessage.fromAssistant(conversation.id(), ANSWER, null, Instant.now()));
        ChatMessage mine = messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), ANSWER, Instant.now()));
        signIn(owner);

        mvc.perform(get(path(answer)).param("url", "https://evil.example.com/x.png"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("ANSWER_PHOTO_UNKNOWN"));
        mvc.perform(get(path(mine)).param("url", PHOTO))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("ANSWER_PHOTO_UNKNOWN"));
    }


    @Test
    @DisplayName("다른 사람의 대화에 있는 답 사진은 받을 수 없다")
    void rejectsOtherUsersConversation() throws Exception {
        ChatMessage answer = messages.save(ChatMessage.fromAssistant(conversation.id(), ANSWER, null, Instant.now()));
        signIn(other);

        mvc.perform(get(path(answer)).param("url", PHOTO))
            .andExpect(status().isNotFound());
    }


    @Test
    @DisplayName("답을 저장한 뒤 7일이 지나면 사진을 받지 않고 410 ANSWER_PHOTO_EXPIRED 이다")
    void rejectsExpiredAnswer() throws Exception {
        ChatMessage answer = messages.save(ChatMessage.fromAssistant(conversation.id(), ANSWER, null, Instant.now()));
        jdbc.update("UPDATE chat_message SET created_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minus(Duration.ofDays(7)).minusSeconds(60)), answer.id());
        signIn(owner);

        mvc.perform(get(path(answer)).param("url", PHOTO))
            .andExpect(status().isGone())
            .andExpect(jsonPath("$.code").value("ANSWER_PHOTO_EXPIRED"));
    }


    private String path(ChatMessage message) {
        return "/api/v1/chat/conversations/" + conversation.publicId() + "/messages/" + message.id() + "/photo";
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private void clean() {
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = ?)", TITLE);
    }
}
