package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 상품 페이지 도구가 실행 사용자의 브라우저를 읽는 경로의 응답을 실제 HTTP 경계에서 계약과 대조한다. */
@BackendIntegrationTest
class ProductPageBrowserEndpointTest {
    private static final String PATH = "/internal/hermes/product-page-browser";
    private static final String PROFILE = "product-page-browser-endpoint";
    private static final String TOOL = "product_page_read";

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AgentRepository agents;

    @Autowired
    AllowedPersonRepository allowedPeople;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private String token;
    private String root;
    private AllowedPerson allowed;


    @BeforeEach
    void setUp() {
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        AppUser user = users.save(AppUser.of(UUID.randomUUID() + "@example.test", "사용자", 1L, UserRole.MEMBER));
        // 호출 맥락은 허용된 사용자와 그 profile 의 에이전트로 도는 실행만 받는다
        allowed = allowedPeople.save(AllowedPerson.of(user.email(), user.displayName(), PROFILE));
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "상품", null, Instant.now()));
        token = tokens.issue(PROFILE, "검사").rawToken();
        root = McpCallSigner.newRoot();
        McpCallSigner.agentFor(agents, PROFILE, user.id());
        McpCallSigner.running(executions, agents, user.id(), conversation.id(), PROFILE, root);
    }


    @AfterEach
    void tearDown() {
        allowedPeople.delete(allowed);
    }


    @Test
    @DisplayName("브라우저가 켜져 있지 않은 실행 사용자의 요청은 outcome 이 unavailable 인 200 이고 계약과 맞는다")
    void answersUnavailableWithoutRunningBrowser() throws Exception {
        HttpResponse<String> response = post(token, body(McpCallSigner.context(token, TOOL, root)));

        assertThat(response.statusCode()).as("응답: %s", response.body()).isEqualTo(200);
        JsonNode answer = json.readTree(response.body());
        assertThat(answer.path("outcome").asString()).isEqualTo("unavailable");
        assertThat(answer.has("html")).isFalse();
    }


    @Test
    @DisplayName("profile 토큰이 없으면 본문 없는 401 이고, 다른 도구로 서명한 맥락은 오류 본문과 함께 거절한다")
    void rejectsMissingTokenAndForeignContext() throws Exception {
        HttpResponse<String> anonymous = post(null, body(McpCallSigner.context(token, TOOL, root)));
        assertThat(anonymous.statusCode()).isEqualTo(401);
        assertThat(anonymous.body()).isEmpty();

        HttpResponse<String> foreign = post(token, body(McpCallSigner.context(token, "image_generate", root)));
        assertThat(foreign.statusCode()).as("응답: %s", foreign.body()).isBetween(400, 499);
        assertThat(json.readTree(foreign.body()).path("code").asString()).isNotBlank();
    }


    private ObjectNode body(ObjectNode context) {
        ObjectNode body = json.createObjectNode();
        body.set("_fos_ctx", context);
        body.put("url", "https://shop.example.test/items/1");
        return body;
    }


    private HttpResponse<String> post(String bearer, ObjectNode body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return InternalResponseContract.check(client.send(request.build(), HttpResponse.BodyHandlers.ofString()));
    }
}
