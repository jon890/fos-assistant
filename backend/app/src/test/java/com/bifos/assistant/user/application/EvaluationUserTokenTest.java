package com.bifos.assistant.user.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverridableLiveProperties;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.workspace.config.WorkspaceProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.URI;
import java.net.UnixDomainSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 평가 전용 사용자의 주소로 서명된 일반 토큰이 사람 토큰과 같게 사용자 API 를 쓰는지 실제 HTTP 와 매 요청 인증으로 본다
 * (docs/features/admin/evaluation-user-access/spec.md 의 REQ1 부터 REQ4). 웹 세션은 세션 주소로 같은 토큰을 만들어 보내므로 이 경로를 탄다.
 *
 * <p>작업 폴더 지우기는 운영의 권한 도우미 대신 같은 줄 형식으로 답하는 가짜 unix socket 도우미가 받는다.
 */
@BackendIntegrationTest
class EvaluationUserTokenTest {

    private static final String JWT_SECRET = "test-secret-test-secret-test-secret-test-secret";
    private static final FileTime SAME_TIME = FileTime.from(Instant.parse("2026-12-10T00:00:00Z"));

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    LiveProperties<WorkspaceProperties> workspace;

    @Autowired
    PlatformTransactionManager transactions;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    /** 가짜 도우미가 받은 요청 줄이다. */
    private final List<String> helperCalls = new CopyOnWriteArrayList<>();
    private final List<Long> madeUsers = new ArrayList<>();
    private final List<String> madeEmails = new ArrayList<>();
    private Path root;
    private Path socketDir;
    private ServerSocketChannel helper;
    private ExecutorService helperThread;
    private AppUser human;
    private AppUser evaluation;
    private AppUser other;


    @BeforeEach
    void setUp() throws Exception {
        root = Files.createTempDirectory("eval-token-ws");
        socketDir = Files.createTempDirectory(Path.of("/tmp"), "ev");
        Path socket = socketDir.resolve("d.sock");
        helper = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        helper.bind(UnixDomainSocketAddress.of(socket));
        helperThread = Executors.newSingleThreadExecutor();
        helperThread.submit(this::answerHelperCalls);
        OverridableLiveProperties.during(workspace, new WorkspaceProperties(root.toString(), socket.toString()));

        human = member("human", false);
        evaluation = member("evaluation", true);
        other = member("other", false);
        for (AppUser user : List.of(human, evaluation, other)) {
            Path space = Files.createDirectories(root.resolve("u" + user.id()));
            Path file = Files.writeString(space.resolve("a.txt"), "mine");
            Files.setLastModifiedTime(file, SAME_TIME);
        }
        Files.writeString(root.resolve("u" + other.id()).resolve("other-only.txt"), "other");
    }


    @AfterEach
    void tearDown() throws Exception {
        helperThread.shutdownNow();
        helperThread.awaitTermination(5, TimeUnit.SECONDS);
        helper.close();
        deleteTree(socketDir);
        deleteTree(root);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            madeEmails.forEach(email -> people.findByEmailForUpdate(email).ifPresent(people::delete));
            conversations.findAll().stream().filter(row -> madeUsers.contains(row.userId())).forEach(conversations::delete);
            agents.findAll().stream().filter(agent -> madeUsers.contains(agent.ownerUserId())).forEach(agents::delete);
            users.deleteAllById(madeUsers);
        });
    }


    @Test
    @DisplayName("평가 전용 사용자 토큰으로 부른 작업 폴더 상태, 목록, 지우기가 사람 토큰과 같은 응답이고 지우기는 도우미가 그 사용자 공간으로 받는다")
    void workspaceAnswersLikeHuman() throws Exception {
        assertThat(body(get("/api/v1/workspace", evaluation))).isEqualTo(body(get("/api/v1/workspace", human)));
        assertThat(body(get("/api/v1/workspace/entries", evaluation))).isEqualTo(body(get("/api/v1/workspace/entries", human)));

        HttpResponse<String> evaluationDelete = delete("/api/v1/workspace/entries?path=a.txt", evaluation);
        HttpResponse<String> humanDelete = delete("/api/v1/workspace/entries?path=a.txt", human);

        assertThat(evaluationDelete.statusCode()).isEqualTo(200);
        assertThat(body(evaluationDelete)).isEqualTo(body(humanDelete));
        assertThat(helperCalls).containsExactly("u" + evaluation.id() + " a.txt", "u" + human.id() + " a.txt");
    }


    @Test
    @DisplayName("평가 전용 사용자 토큰으로 관리자 API 는 403 이고, 남의 대화와 남의 작업 폴더 파일은 사람 토큰과 같은 거절이다")
    void refusesAdminAndOthersLikeHuman() throws Exception {
        assertThat(get("/api/v1/admin/people", evaluation).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/admin/people", human).statusCode()).isEqualTo(403);

        UUID othersConversation = othersConversation();
        assertSameRefusal(get("/api/v1/chat/conversations/" + othersConversation, evaluation),
            get("/api/v1/chat/conversations/" + othersConversation, human));
        assertSameRefusal(delete("/api/v1/workspace/entries?path=other-only.txt", evaluation),
            delete("/api/v1/workspace/entries?path=other-only.txt", human));
        assertThat(helperCalls).isEmpty();
    }


    @Test
    @DisplayName("관리자가 평가 전용 사용자의 허용 목록 줄을 끄면 다음 요청부터 401 ACCESS_REVOKED 이고 다시 켜면 통과한다")
    void disablingEvaluationUserRevokesToken() throws Exception {
        assertThat(get("/api/v1/workspace", evaluation).statusCode()).isEqualTo(200);

        setEnabled(evaluation, false);
        HttpResponse<String> revoked = get("/api/v1/workspace", evaluation);
        assertThat(revoked.statusCode()).isEqualTo(401);
        assertThat(json.readTree(revoked.body()).path("code").asString()).isEqualTo("ACCESS_REVOKED");

        setEnabled(evaluation, true);
        assertThat(get("/api/v1/workspace", evaluation).statusCode()).isEqualTo(200);
    }


    @Test
    @DisplayName("웹이 구글 로그인 때 묻는 허용 판정은 평가 전용 사용자 주소를 계속 거절한다")
    void signInCheckStillRefusesEvaluationUser() throws Exception {
        HttpResponse<String> asked = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/signin/allowed"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + signInToken())
            .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"" + evaluation.email() + "\"}"))
            .build(), HttpResponse.BodyHandlers.ofString());

        assertThat(asked.statusCode()).isEqualTo(200);
        assertThat(json.readTree(asked.body()).path("allowed").asBoolean()).isFalse();
    }


    private void assertSameRefusal(HttpResponse<String> evaluationAnswer, HttpResponse<String> humanAnswer) throws Exception {
        assertThat(evaluationAnswer.statusCode()).isGreaterThanOrEqualTo(400).isEqualTo(humanAnswer.statusCode());
        assertThat(json.readTree(evaluationAnswer.body()).path("code").asString())
            .isEqualTo(json.readTree(humanAnswer.body()).path("code").asString());
    }


    private UUID othersConversation() {
        return new TransactionTemplate(transactions).execute(status -> {
            String code = "eval-token-" + UUID.randomUUID().toString().substring(0, 8);
            Agent agent = agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
                CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, other.id()));
            return conversations.save(Conversation.startedBy(other.id(), "남의 대화", agent.id(), Instant.now())).publicId();
        });
    }


    private AppUser member(String name, boolean evaluationUser) {
        String email = name + "-" + UUID.randomUUID() + "@example.test";
        people.save(AllowedPerson.of(email, name, name + "-profile"));
        madeEmails.add(AllowedPerson.normalizeEmail(email));
        AppUser user = users.save(AppUser.of(email, name, 1L, UserRole.MEMBER));
        if (evaluationUser) {
            new TransactionTemplate(transactions).executeWithoutResult(status -> users.markEvaluation(user.id(), Instant.now()));
        }
        madeUsers.add(user.id());
        return user;
    }


    private void setEnabled(AppUser user, boolean enabled) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            AllowedPerson row = people.findByEmailForUpdate(AllowedPerson.normalizeEmail(user.email())).orElseThrow();
            if (enabled) {
                row.enable();
            } else {
                row.disable();
            }
            people.save(row);
        });
    }


    private JsonNode body(HttpResponse<String> response) {
        return json.readTree(response.body());
    }


    private HttpResponse<String> get(String target, AppUser user) throws Exception {
        return client.send(request(target, user).GET().build(), HttpResponse.BodyHandlers.ofString());
    }


    private HttpResponse<String> delete(String target, AppUser user) throws Exception {
        return client.send(request(target, user).DELETE().build(), HttpResponse.BodyHandlers.ofString());
    }


    private HttpRequest.Builder request(String target, AppUser user) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + target)).header("Authorization", "Bearer " + jwt(user));
    }


    /** 운영 쪽이 관리자 토큰을 만들 때와 같은 서명 key 로 그 사용자 주소의 짧은 일반 토큰을 만든다. */
    private String jwt(AppUser user) {
        Instant now = Instant.now();
        return Jwts.builder()
            .subject(user.email())
            .claim("name", user.displayName())
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plus(Duration.ofMinutes(10))))
            .signWith(Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8)))
            .compact();
    }


    private String signInToken() {
        return Jwts.builder()
            .claim("purpose", "signin")
            .issuedAt(Date.from(Instant.now()))
            .expiration(Date.from(Instant.now().plusSeconds(120)))
            .signWith(Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8)))
            .compact();
    }


    /** 요청 줄마다 주인과 경로를 적고 파일 하나를 지웠다고 답한다. 소켓을 닫으면 끝난다. */
    private void answerHelperCalls() {
        while (helper.isOpen()) {
            try (SocketChannel call = helper.accept()) {
                JsonNode asked = json.readTree(readLine(call));
                helperCalls.add(asked.get("owner").asString() + " " + asked.get("path").asString());
                ByteBuffer out = ByteBuffer.wrap("{\"ok\":true,\"kind\":\"FILE\",\"entries\":1,\"bytes\":4}\n".getBytes(StandardCharsets.UTF_8));
                while (out.hasRemaining()) {
                    call.write(out);
                }
            } catch (IOException ex) {
                return;
            }
        }
    }


    private static String readLine(SocketChannel channel) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        ByteBuffer one = ByteBuffer.allocate(1);
        while (channel.read(one) > 0) {
            one.flip();
            byte read = one.get();
            if (read == '\n') {
                break;
            }
            line.write(read);
            one.clear();
        }
        return line.toString(StandardCharsets.UTF_8);
    }


    private static void deleteTree(Path target) throws IOException {
        if (target == null || !Files.exists(target)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(target)) {
            for (Path each : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(each);
            }
        }
    }
}
