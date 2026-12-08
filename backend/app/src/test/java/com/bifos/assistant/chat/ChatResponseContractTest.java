package com.bifos.assistant.chat;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

/**
 * 다른 테스트가 부르지 않는 대화 영역 경로의 응답을 실제 보안 필터와 함께 계약과 대조한다.
 *
 * <p>나머지 대화 영역 경로는 그 경로를 부르는 기존 테스트가 {@link ChatResponseContract} 로 대조한다.
 */
@BackendIntegrationTest
class ChatResponseContractTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));

    @Autowired
    WebApplicationContext context;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mvc;
    private AppUser owner;
    private CurrentUser current;


    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
            .apply(springSecurity())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
        String name = "chat-contract-" + UUID.randomUUID().toString().substring(0, 8);
        owner = users.save(AppUser.of(name + "@example.com", name, 1L, UserRole.MEMBER));
        primaries.make(owner, agents.save(Agent.of(
            name, name, name, "http://agent-runtime.test/p/" + name, CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE, owner.id())));
        current = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
    }


    @Test
    @DisplayName("기본 대화를 열기 전 찾기는 404 오류 본문이고, 연 뒤 찾기와 번호 조회는 계약의 모양이다")
    void roomResponsesMatchContract() throws Exception {
        mvc.perform(signed(get("/api/v1/chat/conversations/room"))).andExpect(status().isNotFound());
        mvc.perform(signed(post("/api/v1/chat/conversations/room"))).andExpect(status().isOk());
        Conversation room = chat.openRoom(current);

        mvc.perform(signed(get("/api/v1/chat/conversations/room"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.purpose").value("ROOM"));
        mvc.perform(signed(get("/api/v1/chat/conversations/by-number/{number}", room.id()))).andExpect(status().isOk());
        mvc.perform(signed(post("/api/v1/chat/conversations")).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isOk());
    }


    @Test
    @DisplayName("기본 대화의 목록 조회는 항목이 없어도 계약의 모양으로 답한다")
    void roomListsMatchContract() throws Exception {
        UUID room = chat.openRoom(current).publicId();

        for (String suffix : new String[] {"running", "messages/page", "pending", "follow-ups", "live-images", "memory-captures",
            "connector-actions", "connector-conversation-grants", "product-offers", "media-observations"}) {
            mvc.perform(signed(get("/api/v1/chat/conversations/{id}/" + suffix, room))).andExpect(status().isOk());
        }
        mvc.perform(signed(get("/api/v1/chat/conversations/{id}/executions/{executionId}/browser-card", room, 1L)))
            .andExpect(status().is4xxClientError());
        mvc.perform(signed(get("/api/v1/chat/skill-delegations/targets"))).andExpect(status().isOk());
        mvc.perform(signed(get("/api/v1/chat/model-tiers").param("agentCode", owner.displayName()).param("conversationId",
            room.toString()))).andExpect(status().isOk());
    }


    @Test
    @DisplayName("보통 대화의 이름 바꾸기 거절, 모델 칸 고르기, 지우기와 관리자 아닌 그룹 칸 바꾸기가 계약을 따른다")
    void conversationChangesMatchContract() throws Exception {
        transactions.executeWithoutResult(status -> users.markEvaluation(owner.id(), Instant.now()));
        UUID conversation = chat.startEmpty(current, null).publicId();
        // 평가 전용 사용자는 로그인하지 못한다. 보통 대화만 만든 뒤 표시를 되돌려 사람 사용자로 부른다.
        jdbc.update("UPDATE app_user SET evaluation = FALSE WHERE id = ?", owner.id());

        mvc.perform(signed(patch("/api/v1/chat/conversations/{id}", conversation))
            .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"새 이름\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(signed(put("/api/v1/chat/conversations/{id}/model-tier", conversation))
            .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"TIER\",\"tier\":\"MEDIUM\"}"))
            .andExpect(status().is2xxSuccessful());
        mvc.perform(signed(get("/api/v1/chat/conversations/{id}", conversation))).andExpect(status().isOk());
        mvc.perform(signed(put("/api/v1/chat/model-tiers/group"))
            .contentType(MediaType.APPLICATION_JSON).content("{\"tiers\":[]}"))
            .andExpect(status().is4xxClientError());
        mvc.perform(signed(delete("/api/v1/chat/conversations/{id}", conversation))).andExpect(status().isNoContent());
        mvc.perform(signed(get("/api/v1/chat/conversations/{id}", conversation))).andExpect(status().isNotFound());
    }


    private MockHttpServletRequestBuilder signed(MockHttpServletRequestBuilder request) {
        String jwt = Jwts.builder()
            .subject(owner.email())
            .expiration(Date.from(Instant.now().plusSeconds(60)))
            .signWith(KEY)
            .compact();
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);
    }
}
