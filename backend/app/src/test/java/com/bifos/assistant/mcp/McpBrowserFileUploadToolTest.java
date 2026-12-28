package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.FakeBrowserScreens;
import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Acted;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserScreenLink.FileRefusal;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserFiles;
import com.bifos.assistant.testsupport.FakeCdpTargets;
import com.bifos.assistant.testsupport.McpInvalidParams;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.SwitchableLoginJudgeRuns;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 HTTP 경계에서 {@code browser_file_upload} 가 요청자의 파일만 지금 화면에 넣고 실패를 숨기지 않는 것을 확인한다. 브라우저 서비스만 대역이다. */
@BackendIntegrationTest
@OverrideProperties("assistant.browser.enabled=true")
class McpBrowserFileUploadToolTest {
    private static final String PROFILE = "mcp-browser-upload";
    private static final byte[] PDF = "%PDF-1.4\n합성 안내문 본문\n%%EOF".getBytes(StandardCharsets.UTF_8);
    private static final byte[] CSV = "품목,수량\n공책,2\n".getBytes(StandardCharsets.UTF_8);
    private static final String FORM = """
        {"result":{"value":{"url":"https://club.example.com/apply","title":"모임 신청","text":"신청서","elements":[
        {"ref":"e1","kind":"input","input_type":"file","label":"안내문","effect":"blocked","file":{"accept":".pdf","multiple":true,"chosen":[]}},
        {"ref":"e2","kind":"button","label":"파일 고르기","effect":"blocked"}]}}}""";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AgentTokenRepository tokenRows;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ArtifactPutFiles putFiles;

    @Autowired
    ArtifactVaultService vault;

    @Autowired
    AttachmentService attachments;

    @Autowired
    FakeBrowserFiles files;

    @Autowired
    FakeBrowserScreens screens;

    @Autowired
    FakeCdpTargets cdp;

    @Autowired
    SwitchableLoginJudgeRuns judgeRuns;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private AppUser mom;
    private Agent agent;
    private String token;
    private String root;
    private AgentExecution run;
    private Conversation conversation;


    @BeforeEach
    void setUp() {
        tokenRows.deleteAll();
        dad = users.save(AppUser.of("upload-dad-" + UUID.randomUUID() + "@example.com", "아빠", 4482L, UserRole.MEMBER));
        mom = users.save(AppUser.of("upload-mom-" + UUID.randomUUID() + "@example.com", "엄마", 4482L, UserRole.MEMBER));
        token = tokens.issue(PROFILE, "browser-upload").rawToken();
        agent = agents.save(Agent.of(
            "browser-upload-agent", "올리기 비서", PROFILE, "http://runtime.test/p/" + PROFILE, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, dad.id()));
        conversation = conversations.save(Conversation.startedBy(dad.id(), "올리는 대화", agent.id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        judgeRuns.answer("{\"login\": false}");
    }


    @Test
    @DisplayName("내 파일과 이 대화에 올린 파일을 원본 바이트 그대로 한 번에 넣고, 결과에 파일 이름과 사이트를 알려 준다. 내용은 결과에 없다")
    void uploadsOwnFilesTogether() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        long attached = attach(dad, conversation, "준비물.csv", CSV);
        openForm();

        Answer result = upload("e1", "/files?item=" + mine, "attachment:" + attached);

        assertThat(result.error()).as(result.text()).isFalse();
        UploadedFiles output = json.readValue(result.text(), UploadedFiles.class);
        assertThat(output.status()).isEqualTo("uploaded");
        assertThat(output.files()).containsExactly("모임 안내.pdf", "준비물.csv");
        assertThat(output.site()).isEqualTo("club.example.com");
        assertThat(output.message()).contains("browser_page_read", "제출 단추는 누르지 않았다", "넣자마자 올라갔을 수 있으니", "어느 사이트의 어디에");
        assertThat(result.text()).doesNotContain("합성 안내문 본문", "공책");
        assertThat(files.copies()).extracting(UploadFile::body).containsExactly(PDF, CSV);
        assertThat(files.copies()).extracting(UploadFile::name).containsExactly("모임 안내.pdf", "준비물.csv");
        assertThat(files.copies()).extracting(UploadFile::type).containsExactly("application/pdf", "text/csv");
        assertThat(screens.acts).singleElement().satisfies(act -> assertThat(act.steps()).singleElement().satisfies(step -> {
            assertThat(step.action()).isEqualTo(BrowserScreenLink.UPLOAD);
            assertThat(step.target().ref()).isEqualTo("e1");
            assertThat(step.files()).isEqualTo(files.copies());
        }));
    }


    @Test
    @DisplayName("넣자마자 화면이 양식을 보냈거나 옮겨 갔으면 이미 게시됐을 수 있다고 알리고 다시 제출하지 말라고 한다")
    void tellsWhenPageMovedAfterUpload() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        openForm();
        screens.acting = act -> {
            Acted done = FakeBrowserScreens.stoppedAt(act, 1, null);
            return new BrowserScreenLink.Done<>(new Acted(done.tabId(), 1, null, done.steps(), null, PageDialogs.NONE, null, null, true, true));
        };

        Answer result = upload("e1", "/files?item=" + mine);

        assertThat(result.error()).as(result.text()).isFalse();
        UploadedFiles output = json.readValue(result.text(), UploadedFiles.class);
        assertThat(output.status()).isEqualTo("uploaded");
        assertThat(result.text()).as("이번 올리기가 띄운 화면이 아직 뜨는 중이다").contains("page_loading");
        assertThat(output.message()).contains("이미 제출되거나 게시됐을 수 있다", "다시 넣거나 제출하지 않는다");
    }


    @Test
    @DisplayName("사람이 없는 예약 실행과 그 실행이 맡긴 일에서는 까닭을 알리고 파일을 읽지도 보내지도 않는다")
    void refusesUnattendedRuns() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        openForm();
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", run.id());
        String scheduled = root;
        root = McpCallSigner.newRoot();
        executions.save(AgentExecution.builder()
            .userId(dad.id()).agentId(agent.id()).conversationId(conversation.id())
            .profileName(PROFILE).hermesSessionId(root).parentExecutionId(run.id()).rootExecutionId(run.id())
            .costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING).startedAt(Instant.now()).build());
        String delegated = root;

        for (String session : List.of(scheduled, delegated)) {
            root = session;
            assertThat(refused("/files?item=" + mine)).contains("사람이 없는 예약 실행", "다음 대화에서");
        }
        assertNothingSent();
    }


    @Test
    @DisplayName("예약 작업에서 이어진 답은 사람이 답한 뒤여도 파일을 보내지 않는다. 빠지면 예약이 읽은 바깥 글로 사용자의 파일이 나간다")
    void refusesRunContinuedFromSchedule() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        openForm();
        jdbc.update("UPDATE agent_execution SET view_only = TRUE, from_unattended_work = FALSE WHERE id = ?", run.id());

        assertThat(refused("/files?item=" + mine)).contains("VIEW_ONLY", "예약 작업에서 이어진 답", "직접 부탁하면");
        assertNothingSent();
    }


    @Test
    @DisplayName("남의 파일, 지운 파일, 없는 번호, 다른 대화의 첨부, 남의 첨부는 모두 같은 답으로 거절하고 브라우저에 아무것도 보내지 않는다")
    void refusesFilesOfOthersAsMissing() throws Exception {
        long deleted = keep(dad, "지운 글.txt", CSV);
        vault.delete(dad.id(), deleted);
        Conversation other = conversations.save(Conversation.startedBy(dad.id(), "다른 대화", agent.id(), Instant.now()));
        Conversation theirs = conversations.save(Conversation.startedBy(mom.id(), "엄마 대화", agent.id(), Instant.now()));
        openForm();

        List<String> answers = List.of(
            refused("/files?item=" + keep(mom, "엄마 글.txt", CSV)), refused("/files?item=" + deleted), refused("/files?item=999999999"),
            refused("attachment:" + attach(dad, other, "a.csv", CSV)), refused("attachment:" + attach(mom, theirs, "b.csv", CSV)),
            refused("attachment:999999999"));

        assertThat(answers).allSatisfy(answer -> assertThat(answer).contains("NOT_FOUND").doesNotContain("엄마 글", "지운 글"));
        assertThat(answers.stream().distinct()).as("남의 파일이 있는지 알 수 없다").hasSize(1);
        assertNothingSent();
    }


    @Test
    @DisplayName("지운 첨부는 다시 올려 달라고 안내하고, 한 파일이라도 읽지 못하면 다른 파일도 올리지 않는다")
    void refusesWhenOneFileIsGone() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        long gone = attach(dad, conversation, "준비물.csv", CSV);
        attachments.deleteByUser(current(dad), conversation.id(), gone);
        openForm();

        assertThat(refused("/files?item=" + mine, "attachment:" + gone)).contains("ATTACHMENT_GONE", "다시 올려");
        assertNothingSent();
    }


    @Test
    @DisplayName("요청자 혼자 쓰는 에이전트가 아니면 내 파일도 첨부도 올리지 않는다")
    void refusesSharedAgent() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        long attached = attach(dad, conversation, "준비물.csv", CSV);
        openForm();
        for (Long owner : new Long[] {null, mom.id()}) {
            jdbc.update("UPDATE agent SET owner_user_id = ? WHERE id = ?", owner, agent.id());

            assertThat(refused("/files?item=" + mine)).contains("NOT_ALLOWED");
            assertThat(refused("attachment:" + attached)).contains("NOT_ALLOWED");
        }
        assertNothingSent();
    }


    @Test
    @DisplayName("서버 경로와 다른 주소는 파일로 읽지 않고, ref 모양이 틀리거나 파일이 없거나 열 개를 넘으면 인자 오류다")
    void refusesPathsAndBadArguments() throws Exception {
        openForm();
        for (String link : List.of("/etc/hosts", "/workspace/a.pdf", "file:///a.pdf", "../a.pdf", "https://files.example.com/a.pdf", "attachment:0")) {
            assertThat(refused(link)).as(link).contains("INVALID_FILE");
        }
        assertThat(upload("첫 칸", "/files?item=1").invalidParams()).isTrue();
        assertThat(upload("e1").invalidParams()).isTrue();
        assertThat(upload("e1", IntStream.rangeClosed(1, 11).mapToObj(i -> "/files?item=" + i).toArray(String[]::new)).invalidParams()).isTrue();
        assertNothingSent();
    }


    @Test
    @DisplayName("합쳐서 20MB 를 넘으면 까닭을 알리고 브라우저에 보내지 않는다")
    void refusesTooLargeTogether() throws Exception {
        byte[] large = new byte[11 * 1024 * 1024];
        Arrays.fill(large, (byte)'a');
        long first = keep(dad, "긴 글 1.txt", large);
        large[0] = 'b';
        long second = keep(dad, "긴 글 2.txt", large);
        openForm();

        assertThat(refused("/files?item=" + first, "/files?item=" + second)).contains("TOO_LARGE", "20MB", "나눠 올린다");
        assertNothingSent();
    }


    @Test
    @DisplayName("화면이 형식을 받지 않거나 하나만 받거나 고르는 창이 열리지 않으면 올렸다고 하지 않고 까닭과 다음 방법을 알린다")
    void tellsWhyPageRefused() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        openForm();
        for (FileRefusal refusal : FileRefusal.values()) {
            screens.acting = act -> {
                Acted stopped = FakeBrowserScreens.stoppedAt(act, 0, BrowserScreenLink.REFUSED);
                return new BrowserScreenLink.Done<>(new Acted(stopped.tabId(), 0, stopped.stopped(), stopped.steps(), null, PageDialogs.NONE, null, refusal));
            };
            read();

            String answer = refused("/files?item=" + mine);

            assertThat(answer).as(refusal.name()).contains("올렸다고 말하지 않는다").contains(switch (refusal) {
                case ACCEPT -> "받는 형식";
                case MULTIPLE -> "하나만 받는 칸";
                case NO_CHOOSER -> "창이 열리지 않아";
            });
        }
    }


    @Test
    @DisplayName("사본을 브라우저로 보내지 못하면 화면에서 아무것도 하지 않고 올리지 않았다고 알린다")
    void tellsCopyNotSent() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        openForm();
        files.breakCopies();

        assertThat(refused("/files?item=" + mine)).contains("보내지 못해", "올렸다고 말하지 않는다");
        assertThat(screens.acts).isEmpty();
    }


    @Test
    @DisplayName("로그인 화면이나 본인 인증 화면이라는 까닭으로는 올리기를 거절하지 않는다. 화면 조작과 같은 규칙이다")
    void uploadsOnLoginAndIdentityScreen() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        openForm();
        judgeRuns.answer("{\"login\": true, \"stage\": \"credentials\"}");
        cdp.pageRead = FORM.replace("\"elements\":", "\"authentication_required\":true,\"elements\":");
        read();

        Answer uploaded = upload("e1", "/files?item=" + mine);

        assertThat(uploaded.error()).as(uploaded.text()).isFalse();
        assertThat(screens.acts).hasSize(1);
    }


    @Test
    @DisplayName("사용자가 로그인 카드를 쓰는 탭에는 파일을 보내지 않는다. 빠지면 사람이 값을 넣는 화면을 비서가 바꾼다")
    void refusesWhileLoginCardWaits() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        openForm();
        judgeRuns.answer("{\"login\": true, \"stage\": \"credentials\"}");
        cdp.loginForm = """
            {"result":{"value":{"url":"https://club.example.com/apply","top":true,"timeOrigin":1.5,"newPassword":false,"fields":[
            {"n":0,"kind":"username","empty":true},{"n":1,"kind":"password","empty":true}]}}}""";
        assertThat(call("browser_login_needed", new NoArguments()).text()).contains("login_required");

        assertThat(refused("/files?item=" + mine)).contains("not_your_turn");
        assertNothingSent();
    }


    @Test
    @DisplayName("작업 기록과 실행 기록에는 올린 파일의 이름이 남지 않는다")
    void keepsNamesOutOfRecords() throws Exception {
        long mine = keep(dad, "모임 안내.pdf", PDF);
        openForm();

        assertThat(upload("e2", "/files?item=" + mine).error()).isFalse();

        List<String> recorded = jdbc.queryForList("SELECT summary FROM work_log WHERE user_id = ?", String.class, dad.id());
        assertThat(recorded).contains("club.example.com에서 파일을 올렸다").allSatisfy(line -> assertThat(line).doesNotContain("모임 안내"));
    }


    private long keep(AppUser owner, String name, byte[] body) {
        return putFiles.putFromBrowser(owner.id(), conversation.id(), agent.id(), name, body, null, Duration.ofSeconds(10)).item().id();
    }


    private long attach(AppUser owner, Conversation chat, String name, byte[] body) {
        return attachments.upload(current(owner), chat.id(), name, "text/csv", body.length, () -> new ByteArrayInputStream(body)).id();
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    /** 신청서 화면을 열고 비서가 읽는다. */
    private void openForm() throws Exception {
        Answer opened = call("browser_page_open", new OpenArguments("https://club.example.com/apply"));
        assertThat(opened.error()).as(opened.text()).isFalse();
        cdp.pages.replaceAll(page -> new BrowserWindow(page.id(), "모임 신청", "https://club.example.com/apply"));
        cdp.pageRead = FORM;
        read();
    }


    private void read() throws Exception {
        Answer read = call("browser_page_read", new NoArguments());
        assertThat(read.error()).as(read.text()).isFalse();
    }


    private String refused(String... links) throws Exception {
        Answer result = upload("e1", links);
        assertThat(result.error()).as(result.text()).isTrue();
        return result.text();
    }


    private void assertNothingSent() {
        assertThat(files.copies()).isEmpty();
        assertThat(screens.acts).isEmpty();
    }


    private Answer upload(String ref, String... links) throws Exception {
        return call("browser_file_upload", new UploadArguments(ref, List.of(links)));
    }


    private Answer call(String tool, Record arguments) throws Exception {
        String request = json.writeValueAsString(new ToolRequest("2.0", 1, "tools/call", new ToolParams(tool, arguments)));
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner.withContext(request, token, root)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        JsonNode result = body.path("result");
        return new Answer(result.path("isError").asBoolean(), McpInvalidParams.is(body), result.path("content").path(0).path("text").asString());
    }


    private record ToolRequest(String jsonrpc, int id, String method, ToolParams params) {
    }

    private record ToolParams(String name, Record arguments) {
    }

    private record OpenArguments(String url) {
    }

    private record NoArguments() {
    }

    private record UploadArguments(String ref, List<String> files) {
    }

    /** 도구가 비서에게 준 답이다. */
    private record Answer(boolean error, boolean invalidParams, String text) {
    }

    /** 파일을 넣은 답의 글이다. */
    private record UploadedFiles(String status, List<String> files, String site, String message) {
    }
}
