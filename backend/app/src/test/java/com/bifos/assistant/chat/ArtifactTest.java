package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.ArtifactCleaner;
import com.bifos.assistant.chat.artifact.application.ArtifactService;
import com.bifos.assistant.chat.artifact.application.WorkFolderNotice;
import com.bifos.assistant.chat.artifact.application.ChatArtifactWriter;
import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.artifact.config.ArtifactProperties;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.infra.ArtifactFoundFile;
import com.bifos.assistant.chat.artifact.infra.ArtifactRemoved;
import com.bifos.assistant.chat.artifact.infra.ArtifactStore;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.skill.upload.domain.SkillAgentNotice;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 에이전트가 대화 폴더에 만든 HTML 을 답에 묶고, 그 폴더의 파일을 스크립트가 돌지 않는 머리글과 함께 주는 것을
 * 확인한다.
 *
 * <p>폴더 밖 판정과 머리글은 실제 서버와 HTTP 클라이언트로 본다. 정규화되지 않은 경로는 컨트롤러 앞의 방화벽이
 * 거절하는데, 그 층은 실제 요청이 지나야 확인된다.
 */
@BackendIntegrationTest
class ArtifactTest {

    private static final String JWT_SECRET = "test-secret-test-secret-test-secret-test-secret";
    private static final String AGENT_ARTIFACT_ROOT = "/agent-side/artifacts";
    private static final String PREAMBLE_GUIDE = "이 폴더는 사용자가 HTML 페이지나 이미지처럼 대화에 붙여 받을 결과물을 요청했을 때만 쓴다. 그런 요청이 없으면 이 폴더에 파일을 만들지 않고 답을 글로만 한다.\n"
        + "이 폴더에 결과물을 저장할 때 artifact_write 도구가 있으면 그것으로 저장한다. conversation_id 는 비우면 이 대화에 쓴다. path 는 상대 경로로 쓴다.\n"
        + "artifact_write 도구가 없고 파일 도구가 있으면 위 폴더에 결과물 파일을 직접 쓴다.\n"
        + "artifact_write 에서는 HTML 과 CSS 는 content, HTML 이 부를 인터넷의 사진은 source_url 을 쓴다. 둘 중 하나만 넣는다. 실행 공간의 파일은 content 에 본문을 넣는다. 파일 하나는 5MB 까지다.\n"
        + "HTML 이 사진을 부를 때는 이 폴더 안의 상대 경로를 쓴다.\n"
        + "이 폴더 경로와 파일 경로를 답에 쓰지 않는다. 만든 결과물은 답 아래에 자동으로 붙는다.\n"
        + "만든 그림을 확인하거나 검수하려면 vision_analyze 도구의 image_url 에 generated:<그림 제목> 을 넣는다.\n"
        + "만든 그림은 대화 결과물 폴더의 파일 경로를 read_file 등 파일 도구나 file_space_read 로 읽지 않는다.\n"
        + "아래 열여덟 줄은 image_generate 도구가 있고 사용자가 그림을 만들거나 고쳐 달라고 했을 때만 따른다.\n"
        + "- image_generate 로 만든 그림은 이 대화에 자동으로 저장되고 사용자의 화면에 보인다."
        + " artifact_write 나 파일 도구로 옮기지 않고, 답에 파일 경로나 MEDIA: 를 쓰지 않는다.\n"
        + "- 그림 지시문(prompt)은 사용자의 부탁을 그대로 넘기지 않는다."
        + " 그릴 대상, 구도, 화풍, 조명, 바꾸지 말고 지킬 것을 담아 한국어로 자세히 쓴다.\n"
        + "- 지시문의 첫 줄에 「제목: <짧은 한국어 제목>」 을 적고 둘째 줄부터 지시문을 쓴다.\n"
        + "- 사람이 나오는 그림을 새로 그릴 때는 지시문에 「인물 N명」 처럼 인물 수를 숫자로 적고,"
        + " 사람마다 「- 인물1: 생김새(나이대, 머리, 체격), 옷, 신발」 처럼 한 줄씩 적는다.\n"
        + "- 같은 인물이 나오는 다음 장면을 그릴 때는 사용자가 「이어서」 라고 하지 않아도 앞 그림을 reference_image_urls 에 generated:<그림 제목> 으로 넣는다."
        + " 바탕(image_url)에 넣지 않고 구도는 새로 잡는다. 앞 지시문의 인물 줄을 글자 그대로 다시 적고,"
        + " 아래 「이 대화에서 만든 그림」 에서 앞 그림 제목 뒤에 참고 링크가 있으면 그 링크도 link: 로 함께 넣는다."
        + " 그 링크만 쓸 수 없다는 결과를 받으면 링크를 빼고 앞 그림만 참고로 다시 그리고, 링크 사진을 쓰지 못했다고 답에 적는다."
        + " 앞 그림이 「이 대화에서 만든 그림」 에 없거나 앞 그림을 쓸 수 없다는 결과를 받으면 참고 없이 인물 줄만으로 그리고, 앞 그림을 참고하지 못했다고 답에 적는다.\n"
        + "- aspect_ratio 는 늘 적는다. 사용자가 비율이나 구도를 말했거나 쓰임새로 분명하면 그것을 따른다"
        + "(프로필 사진은 얼굴 위주로 square, 블로그 대표 사진은 landscape)."
        + " 그렇지 않으면 사람이나 동물 여럿, 풍경, 물건 여럿은 landscape, 한 사람이나 동물 하나, 물건 하나는 square 다."
        + " 얼굴 위주로 정한 때가 아니면 사람은 머리부터 발까지 들어오고 얼굴이 잘 보이게 지시문에 적는다.\n"
        + "- 이 대화에 보낸 사진이나 이 대화에서 만든 그림을 바탕으로 고칠 때는 바탕 한 장을 image_url 에, 참고할 것을 reference_image_urls 에 넣는다."
        + " 사진은 attachment:<사진 참조 목록의 attachment_id>, 만든 그림은 generated:<그림 제목> 으로 적는다.\n"
        + "- 사용자가 이 대화에 보낸 링크(상품 페이지나 사진 주소)의 사진을 바탕이나 참고로 쓸 때는 link:<사용자가 보낸 주소 그대로> 로 적는다."
        + " 보낸 링크가 상품 페이지면 사진은 서버가 고르므로, 사용자가 그 페이지의 특정 사진(뒷면, 다른 색)을 달라고 한 때가 아니면"
        + " 읽어서 나온 사진 주소가 아니라 그 페이지 주소를 그대로 적는다.\n"
        + "- 웹 검색(web_search)과 페이지 읽기(web_extract) 결과에 나온 페이지 주소나 사진 주소의 사진을 바탕이나 참고로 쓸 때도"
        + " link:<결과에 나온 주소 그대로> 로 적는다. 주소를 고치거나 지어내지 않는다. 스스로 적어 넣어 읽은 주소는 쓰지 못한다."
        + " 검색으로 상품 페이지 주소를 찾았고 product_page_read 도구가 있으면 그 도구로 페이지를 읽고, 사진 후보가 있으면"
        + " 위 줄과 같이 읽어서 나온 사진 주소가 아니라 그 페이지의 검색 결과 주소를 그대로 적는다."
        + " 결과에 / 나 // 로 시작하는 꼴로 나온 사진 주소는 그 페이지의 주소를 기준으로 완전한 https:// 주소로 적는다.\n"
        + "- 바탕과 참고에는 attachment:, generated:, link: 가리킴만 쓰고 파일 경로나 맨 주소는 쓰지 않는다.\n"
        + "- 사용자가 특정 상품(양말, 신발, 옷), 사물, 장소나 건물을 이름으로 말하며 그림을 부탁하면 「찾아서」 라고 하지 않아도"
        + " web_search 로 그 사진을 찾아 위 link: 줄대로 참고로 넣는다. 사용자가 그 대상의 사진을 올렸거나 링크를 보냈으면 그것을 쓰고 찾지 않는다."
        + " 「고양이」, 「바닷가」 처럼 특정 대상이 아닌 것은 찾지 않는다."
        + " 사진을 찾을 때는 web_search 와 읽기 도구를 직접 부른다. 상품 페이지는 product_page_read 가 있으면 그것으로 읽고, 나머지는 web_extract 로 읽는다."
        + " execute_code 안에서 부른 검색과 읽기의 결과에 나온 주소는 쓰지 못한다.\n"
        + "- 실존 인물의 얼굴, 로고, 캐릭터 자체를 참고하려고 사진을 찾지 않는다. 그런 부탁이면 찾아서 참고할 수 없다는 것과"
        + " 사진을 직접 올리거나 링크를 보내는 방법을 알린다. 캐릭터나 로고가 든 상품이라도 실제로 파는 상품이면 찾는다.\n"
        + "- 찾은 사진이 여러 장이면 부탁에 가장 맞는 것을 골라 묻지 않고 바로 그린다. 대상 하나에 한 장이 기본이고, 앞과 옆처럼 모양을 알려면 더 필요할 때만 더 넣는다."
        + " 사람이 없는 사진을 먼저 고른다. 사람이 찍힌 사진밖에 없으면 그 사진을 쓰고,"
        + " 지시문에 「참고 사진에서는 상품의 모양과 색만 쓰고 사진 속 사람의 얼굴과 생김새는 쓰지 않는다」 를 적는다.\n"
        + "- 찾은 사진을 받지 못했다는 결과를 받으면 결과에 나온 다른 사진(다른 판매처의 같은 상품)으로 바꿔 다시 부른다. 그림 한 장에 다른 사진 3장까지다."
        + " 사용자가 보낸 링크의 사진을 받지 못했을 때도 그 대상이 찾을 수 있는 대상이면 찾아서 같은 방법으로 시도하고, 보낸 링크 대신 찾은 사진을 썼다고 답에 적는다."
        + " 쓸 만한 사진을 찾지 못했거나 모두 받지 못했거나 대상 여럿 가운데 하나라도 사진이 없으면 그림을 만들지 않고,"
        + " 어느 대상의 사진을 찾지 못했는지와 사진을 직접 올리거나 링크를 보내는 방법을 답한다. 그 뒤 사용자가 설명만으로 그려 달라고 하면 그린다.\n"
        + "- 찾은 사진을 참고해 그린 답에는 어떤 사진을 참고했는지 그 사진이 나온 페이지의 링크를 함께 적는다.\n"
        + "- 고치는 지시문에는 바꿀 곳, 그대로 지킬 곳, 참고 사진의 어느 부분을 쓰는지를 적는다."
        + " 올린 사진은 대화에서 몇 번째 사진인지로, 만든 그림은 제목으로 가리키고 입력 순서(바탕이 첫째)를 함께 적는다.\n"
        + "- 올린 사진이나 만든 그림을 바탕(image_url)으로 고칠 때는 인물 수와 사람별 줄을 적지 않고, 바탕에 없는 사람을 더할 때만 그 사람의 줄을 적는다."
        + " aspect_ratio 는 바탕 사진의 비율에 가까운 것을 고른다.\n"
        + "- 그림을 만들지 못했거나 쓸 수 없는 사진이나 링크라는 결과를 받으면 그림 없이 까닭(쓸 수 없는 사진이나 링크와 그 까닭)과 다시 부탁하는 방법을 답한다."
        + " 다만 다음 장면에서 앞 그림(generated:)이나 다시 넣은 링크만 쓸 수 없으면 위 다음 장면 줄대로 그것을 빼고 다시 그린다."
        + " 다음 장면이 아닌데 찾은 사진이나 보낸 링크의 사진을 받지 못했으면 위 다시 시도 줄을 따른다."
        + " 링크를 쓸 수 없으면 사진을 직접 올리는 방법도 알린다.\n"
        + "[파일 공간]\n"
        + "「파일 공간」(「내 파일」)은 이 서비스가 사용자에게 준 파일을 모아 두는 화면이다."
        + " 답에 묶인 HTML 과 image_generate 로 만든 그림은 자동으로 들어간다.\n"
        + "아래 네 줄은 file_space_put 도구가 있을 때만 따른다.\n"
        + "- 사용자에게 줄 파일(엑셀, PDF, 문서, CSV 등)을 만들었거나 사용자가 파일 공간에 넣어 달라고 하면 file_space_put 으로 넣는다."
        + " 짧은 한국어 제목과 한 줄 설명을 붙인다.\n"
        + "- 이미 들어 있는 것(자동으로 들어가는 HTML 과 그림, 결과가 already 인 것)은 다시 넣지 않고 이미 있다고 답한다.\n"
        + "- 도구가 실패하면 넣었다고 답하지 않고 까닭을 알린다.\n"
        + "- 다른 에이전트에게 맡긴 일에서 만든 파일은 그 파일을 만든 에이전트가 직접 넣는다. 맡길 때 넣어 달라고 함께 적는다.";
    private static final String CSP = "sandbox allow-same-origin allow-popups allow-popups-to-escape-sandbox; "
        + "default-src 'none'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; base-uri 'none'; "
        + "form-action 'none'";
    private static final String HTML = "<!doctype html><title>초안</title><p>초안</p>";

    @LocalServerPort
    int port;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    ArtifactService artifactService;

    @Autowired
    GeneratedImageService generatedImages;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ArtifactStore store;

    @Autowired
    ArtifactCleaner cleaner;

    @Autowired
    ArtifactProperties properties;

    @Autowired
    ChatArtifactRepository artifactRows;

    @Autowired
    ChatArtifactWriter artifactWriter;

    @Autowired
    Clock clock;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    HermesRunsClient hermes;

    /** 스트림 경로의 사건 중계는 이 검사가 보는 것이 아니다. 열자마자 끝나게 둔다. */
    @Autowired
    HermesRunEventStream eventStream;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private CurrentUser dad;
    private Path root;


    @BeforeEach
    void setUp() throws IOException {
        stub().reset();
        stub().willReturn(completed("run-1", "만들었어요"));
        artifactRows.deleteAll();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        // 이 서버는 따로 뜬 메모리 데이터베이스를 써서 대화 번호가 겹칠 수 있다. 앞선 실행이 남긴 폴더를 비운다.
        root = Path.of(properties.root()).toAbsolutePath();
        deleteTree(root);
        dad = member("artifact-dad@example.com");
        agentOf(dad, "dad");
    }


    @Test
    @DisplayName("스트림 turn 이 도는 사이 쓴 HTML 하나만 답에 묶이고 사진과 CSS 는 묶이지 않는다")
    void bindsOnlyOneHtmlWrittenDuringStreamTurnNotImagesOrCss() throws Exception {
        Conversation conversation = freshRoom(dad);
        stub().beforeAwait(() -> {
            writeDuringTurn(conversation.id(), "a/index.html", HTML);
            writeDuringTurn(conversation.id(), "a/photo.png", "png");
            writeDuringTurn(conversation.id(), "a/style.css", "p{}");
        });

        chat.stream(dad, conversation.id(), "초안 만들어 줘", null, event -> {
        });

        assertThat(answerArtifacts(conversation))
            .containsExactly(List.of("a/index.html", String.valueOf(htmlBytes()), "false"));
    }


    @Test
    @DisplayName("스트림이 아닌 보내기로 돈 turn 이 쓴 파일도 그 답에 묶인다")
    void bindsFilesWrittenByNonStreamSendToItsReply() throws Exception {
        Conversation conversation = freshRoom(dad);
        stub().beforeAwait(() -> writeDuringTurn(conversation.id(), "a/index.html", HTML));

        HttpResponse<String> sent = post(
            "/api/v1/chat/messages",
            "{\"conversationId\":\"" + conversation.publicId() + "\",\"text\":\"초안 만들어 줘\"}");

        assertThat(sent.statusCode()).as(sent.body()).isEqualTo(200);
        assertThat(answerArtifacts(conversation))
            .extracting(row -> row.getFirst())
            .containsExactly("a/index.html");
    }


    @Test
    @DisplayName("Hermes 로 간 입력은 결과물 폴더 단락으로 시작하고 사용자가 쓴 글로 끝난다")
    void hermesInputStartsWithOutputFolderParagraphAndEndsWithUserText() {
        Conversation conversation = freshRoom(dad);

        chat.send(dad, conversation.id(), "안녕", null);

        assertThat(stub().received())
            .singleElement()
            .extracting(HermesRunCommand::input)
            .isEqualTo("[결과물 폴더]\n"
                + AGENT_ARTIFACT_ROOT + "/" + conversation.id() + "\n"
                + "대화 식별자: " + conversation.publicId() + "\n"
                + PREAMBLE_GUIDE + "\n"
                + "\n"
                + SkillAgentNotice.PARAGRAPH
                // 혼자 쓰는 에이전트라 작업 폴더 단락이 붙는다. 테스트의 Hermes 는 켜진 도구가 없다(file-space-read 스펙 REQ8)
                + WorkFolderNotice.UNREADABLE
                + "안녕");
        assertThat(Files.isDirectory(root.resolve(String.valueOf(conversation.id()))))
            .as("turn 을 시작할 때 대화 폴더를 만든다")
            .isTrue();
    }


    @Test
    @DisplayName("만든 그림이 있는 대화의 입력에는 검수하는 방법과 파일이 남은 그림의 제목이 들어간다")
    void preambleListsLiveGeneratedImageTitles() {
        Conversation conversation = freshRoom(dad);
        generatedImages.save(conversation.id(), dad.id(), "call-key-" + UUID.randomUUID(), "수채화 고양이", "지시문", png(31));
        generatedImages.save(conversation.id(), dad.id(), "call-key-" + UUID.randomUUID(), "지난 그림", "지시문", png(32));
        generatedImages.save(conversation.id(), dad.id(), "call-key-" + UUID.randomUUID(), "새 신발", "지시문", png(33));
        jdbc.update(
            "UPDATE chat_artifact SET deleted_at = CURRENT_TIMESTAMP WHERE conversation_id = ? AND path = ?",
            conversation.id(),
            "generated/지난 그림.png");

        assertThat(artifactService.agentPreamble(conversation, false))
            .contains("vision_analyze 도구의 image_url 에 generated:<그림 제목> 을 넣는다")
            .contains("만든 그림은 generated:<그림 제목> 으로 적는다")
            .contains("이 대화에서 만든 그림: 「새 신발」, 「수채화 고양이」\n")
            .doesNotContain("지난 그림");
    }


    @Test
    @DisplayName("그림 제목 줄에는 그림이 참고한 링크가 제목 뒤에 붙고, 2,048자를 넘는 링크, 풀지 못한 링크, 파일이 지워진 그림의 링크는 빠진다")
    void preambleListsSourceLinksOfLiveGeneratedImages() {
        Conversation conversation = freshRoom(dad);
        String edgeLink = "https://shop.example.com/" + "b".repeat(2048 - "https://shop.example.com/".length());
        String longLink = edgeLink + "c";
        generatedImages.save(
            conversation.id(), dad.id(), "call-key-" + UUID.randomUUID(), "지난 장면", "지시문",
            List.of("https://gone.example.com/1"), png(41));
        generatedImages.save(
            conversation.id(), dad.id(), "call-key-" + UUID.randomUUID(), "공원의 가족", "지시문",
            List.of("https://shop.example.com/goods/1", "https://img.example.com/%EC%96%91%EB%A7%90.png", longLink), png(42));
        generatedImages.save(conversation.id(), dad.id(), "call-key-" + UUID.randomUUID(), "다음 장면", "지시문", List.of(), png(43));
        generatedImages.save(
            conversation.id(), dad.id(), "call-key-" + UUID.randomUUID(), "경계 링크", "지시문", List.of(edgeLink), png(44));
        generatedImages.save(
            conversation.id(), dad.id(), "call-key-" + UUID.randomUUID(), "풀 수 없는 링크", "지시문",
            List.of("https://locked.example.com/1"), png(45));
        jdbc.update(
            "UPDATE chat_artifact SET generation_source_links_key_id = ? WHERE conversation_id = ? AND path = ?",
            Long.MAX_VALUE,
            conversation.id(),
            "generated/풀 수 없는 링크.png");
        jdbc.update(
            "UPDATE chat_artifact SET deleted_at = CURRENT_TIMESTAMP WHERE conversation_id = ? AND path = ?",
            conversation.id(),
            "generated/지난 장면.png");

        assertThat(artifactService.agentPreamble(conversation, false))
            .as("이어지는 장면에서 앞 그림의 링크를 다시 넣을 수 있게 알린다(스펙 generated-image REQ25)")
            .contains("이 대화에서 만든 그림: 「풀 수 없는 링크」, 「경계 링크」(참고 링크: " + edgeLink + "), 「다음 장면」, "
                + "「공원의 가족」(참고 링크: https://shop.example.com/goods/1, https://img.example.com/%EC%96%91%EB%A7%90.png)\n")
            .as("2,048자는 적고 2,049자는 뺀다").doesNotContain(longLink)
            .as("풀지 못한 링크는 빼고 제목만 적는다").doesNotContain("locked.example.com")
            .doesNotContain("gone.example.com");
    }


    @Test
    @DisplayName("Hermes 로 간 입력에 스킬 관리 단락이 들어 있다")
    void hermesInputContainsSkillManagementParagraph() {
        Conversation conversation = freshRoom(dad);

        chat.send(dad, conversation.id(), "안녕", null);

        assertThat(stub().received())
            .singleElement()
            .extracting(HermesRunCommand::input)
            .asString()
            .contains("[스킬 관리]\n")
            .contains("skill_manage 로 스킬을 만들거나 고치지 않는다.");
    }


    @Test
    @DisplayName("turn 이 시작하기 전에 있던 HTML 은 묶이지 않는다")
    void doesNotBindHtmlThatExistedBeforeTurnStarted() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "old.html", HTML, Instant.now().minus(Duration.ofMinutes(5)));
        stub().beforeAwait(() -> writeDuringTurn(conversation.id(), "new.html", HTML));

        chat.send(dad, conversation.id(), "새로 만들어 줘", null);

        assertThat(answerArtifacts(conversation))
            .extracting(row -> row.getFirst())
            .containsExactly("new.html");
    }


    @Test
    @DisplayName("같은 파일을 다음 turn 이 다시 고치면 두 답에 각각 한 행이 생긴다")
    void editingSameFileInNextTurnCreatesOneRowPerReply() throws Exception {
        Conversation conversation = freshRoom(dad);
        stub().beforeAwait(() -> writeDuringTurn(conversation.id(), "a/index.html", HTML));

        chat.send(dad, conversation.id(), "만들어 줘", null);
        chat.send(dad, conversation.id(), "고쳐 줘", null);

        List<Long> answers = assistantMessageIds(conversation.id());
        assertThat(answers).hasSize(2);
        assertThat(artifactRows.findByMessageIdInOrderByIdAsc(answers))
            .extracting(ChatArtifact::messageId, ChatArtifact::path)
            .containsExactly(tuple(answers.get(0), "a/index.html"), tuple(answers.get(1), "a/index.html"));
    }


    @Test
    @DisplayName("답 메시지가 없는 turn 은 폴더에 HTML 이 있어도 묶지 않는다")
    void doesNotBindHtmlForTurnWithoutReplyMessage() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/index.html", HTML, Instant.now());

        artifactService.recordTurn(conversation.id(), null, Instant.now().minus(Duration.ofMinutes(1)));

        assertThat(resultRows()).isEmpty();
    }


    @Test
    @DisplayName("HTML 은 200 이고 스크립트를 막는 머리글이 붙는다")
    void servesHtmlWith200AndScriptBlockingHeaders() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/index.html", HTML, Instant.now());

        HttpResponse<String> response = file(conversation, "a/index.html");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(HTML);
        assertThat(header(response, "Content-Type")).startsWith("text/html").containsIgnoringCase("charset=utf-8");
        assertThat(header(response, "Content-Security-Policy")).isEqualTo(CSP);
        assertThat(header(response, "X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(header(response, "Cache-Control")).isEqualTo("private, no-cache");
    }


    @Test
    @DisplayName("한국어 폴더 이름의 파일도 준다")
    void servesFilesInKoreanFolderName() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "초안/index.html", HTML, Instant.now());

        HttpResponse<String> response = file(conversation, "초안/index.html");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(HTML);
    }


    @Test
    @DisplayName("행이 없는 사진도 폴더 안에 있으면 준다")
    void servesImageWithoutRowIfInsideFolder() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/photo.png", "png", Instant.now());

        HttpResponse<String> response = file(conversation, "a/photo.png");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(header(response, "Content-Type")).isEqualTo("image/png");
        assertThat(header(response, "Content-Security-Policy")).isEqualTo(CSP);
    }


    @Test
    @DisplayName("받지 않는 확장자는 파일이 있어도 ARTIFACT NOT FOUND 다")
    void unacceptedExtensionIsArtifactNotFoundEvenIfFileExists() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/x.svg", "<svg><script>alert(1)</script></svg>", Instant.now());

        HttpResponse<String> response = file(conversation, "a/x.svg");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(code(response)).isEqualTo("ARTIFACT_NOT_FOUND");
    }


    @Test
    @DisplayName("경로에 상위 폴더를 섞으면 폴더 밖 파일을 주지 않는다")
    void doesNotServeFilesOutsideFolderForPathWithParentSegments() throws Exception {
        Conversation conversation = freshRoom(dad);
        store.ensureFolder(conversation.id());
        Path outside = root.resolve("other").resolve("a.html");
        Files.createDirectories(outside.getParent());
        Files.writeString(outside, "SECRET");
        String base = "/api/v1/chat/conversations/" + conversation.publicId() + "/files/";

        // 방화벽이 거절한 요청은 /error 로 넘어가고, 그 경로가 인증에 걸려 403 으로 끝난다. 컨트롤러에는 닿지 않는다.
        for (String raw : List.of("../other/a.html", "%2e%2e/other/a.html", "a/../../other/a.html")) {
            HttpResponse<String> response = get(base + raw);
            assertThat(response.statusCode()).as(raw).isEqualTo(403);
            assertThat(response.body()).as(raw).doesNotContain("SECRET");
        }
    }


    @Test
    @DisplayName("상위 폴더를 가리키는 상대 경로를 직접 풀면 빈 값이다")
    void resolvingRelativePathToParentDirectlyIsEmpty() throws Exception {
        Conversation conversation = freshRoom(dad);
        store.ensureFolder(conversation.id());
        Path outside = root.resolve("other").resolve("a.html");
        Files.createDirectories(outside.getParent());
        Files.writeString(outside, "SECRET");

        assertThat(store.resolveInside(conversation.id(), "../other/a.html")).isEmpty();
    }


    @Test
    @DisplayName("폴더 밖을 가리키는 심볼릭 링크는 ARTIFACT NOT FOUND 다")
    void symlinkPointingOutsideFolderIsArtifactNotFound() throws Exception {
        Conversation conversation = freshRoom(dad);
        Path outside = root.resolve("other").resolve("secret.html");
        Files.createDirectories(outside.getParent());
        Files.writeString(outside, "SECRET");
        Path link = root.resolve(String.valueOf(conversation.id())).resolve("a").resolve("link.html");
        Files.createDirectories(link.getParent());
        Files.createSymbolicLink(link, outside);

        HttpResponse<String> response = file(conversation, "a/link.html");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(code(response)).isEqualTo("ARTIFACT_NOT_FOUND");
        assertThat(response.body()).doesNotContain("SECRET");
    }


    @Test
    @DisplayName("대화 폴더 자체가 다른 대화의 폴더를 가리키는 링크면 ARTIFACT NOT FOUND 다")
    void conversationFolderLinkingToOtherConversationIsArtifactNotFound() throws Exception {
        Conversation other = freshRoom(dad);
        writeAt(other.id(), "a/index.html", "SECRET", Instant.now());
        Conversation conversation = freshRoom(dad);
        Path folder = root.resolve(String.valueOf(conversation.id()));
        if (Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) {
            Files.delete(folder);
        }
        Files.createSymbolicLink(folder, root.resolve(String.valueOf(other.id())));

        HttpResponse<String> response = file(conversation, "a/index.html");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(code(response)).isEqualTo("ARTIFACT_NOT_FOUND");
        assertThat(response.body()).doesNotContain("SECRET");
    }


    @Test
    @DisplayName("허용된 이름의 링크가 폴더 안의 사진을 가리키면 실제 파일의 형식으로 준다")
    void linkWithAllowedNameToImageInFolderServesRealFileType() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/b.png", "png", Instant.now());
        Path folder = root.resolve(String.valueOf(conversation.id())).resolve("a");
        Files.createSymbolicLink(folder.resolve("a.html"), folder.resolve("b.png"));

        HttpResponse<String> response = file(conversation, "a/a.html");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(header(response, "Content-Type")).isEqualTo("image/png");
    }


    @Test
    @DisplayName("읽지 못하는 하위 폴더가 있어도 나머지 HTML 은 찾고 오래된 파일은 지운다")
    void findsOtherHtmlAndDeletesOldFilesDespiteUnreadableSubfolder() throws Exception {
        Conversation conversation = freshRoom(dad);
        Instant startedAt = Instant.now().minus(Duration.ofMinutes(1));
        writeAt(conversation.id(), "ok.html", HTML, Instant.now());
        Conversation stale = freshRoom(dad);
        writeAt(stale.id(), "old/old.html", HTML, Instant.now().minus(Duration.ofDays(40)));
        writeAt(conversation.id(), "locked/hidden.html", HTML, Instant.now());
        Path locked = root.resolve(String.valueOf(conversation.id())).resolve("locked");
        // 권한을 빼도 root 로 도는 실행은 그 폴더를 읽는다. 그래서 읽지 못한 폴더의 파일이 빠졌는지는 단언하지 않고,
        // 나머지를 놓치지 않는다는 것만 본다. 어느 사용자로 돌아도 같은 단언이 성립한다.
        Files.setPosixFilePermissions(locked, Set.of());
        try {
            assertThat(store.changedHtmlSince(conversation.id(), startedAt))
                .extracting(ArtifactFoundFile::path)
                .contains("ok.html");

            List<ArtifactRemoved> removed = store.deleteOlderThan(Instant.now().minus(Duration.ofDays(30)));

            assertThat(removed).extracting(ArtifactRemoved::path).containsExactly("old/old.html");
            assertThat(Files.exists(
                root.resolve(String.valueOf(conversation.id())).resolve("ok.html")))
                    .isTrue();
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
        }
    }


    @Test
    @DisplayName("폴더에 최근에 바뀐 파일이 있으면 그 폴더의 오래된 사진도 지우지 않는다")
    void keepsOldImagesInFolderWithRecentlyChangedFile() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/photo.png", "png", Instant.now().minus(Duration.ofDays(40)));
        writeAt(conversation.id(), "a/index.html", HTML, Instant.now());

        List<ArtifactRemoved> removed = store.deleteOlderThan(Instant.now().minus(Duration.ofDays(30)));

        assertThat(removed).isEmpty();
        assertThat(Files.exists(root.resolve(String.valueOf(conversation.id()))
            .resolve("a")
            .resolve("photo.png")))
                .isTrue();
    }


    @Test
    @DisplayName("남의 대화의 파일은 CONVERSATION NOT FOUND 다")
    void otherUsersConversationFileIsConversationNotFound() throws Exception {
        CurrentUser kid = member("artifact-kid@example.com");
        agentOf(kid, "kid");
        Conversation theirs = freshRoom(kid);
        writeAt(theirs.id(), "a/index.html", HTML, Instant.now());

        HttpResponse<String> response = file(theirs, "a/index.html");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(code(response)).isEqualTo("CONVERSATION_NOT_FOUND");
        assertThat(response.body()).doesNotContain("초안");
    }


    @Test
    @DisplayName("파일 응답에는 약한 ETag 와 Last Modified 가 붙는다")
    void fileResponseCarriesWeakEtagAndLastModified() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/index.html", HTML, Instant.now());

        HttpResponse<String> response = file(conversation, "a/index.html");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(header(response, "ETag")).startsWith("W/\"");
        assertThat(header(response, "Last-Modified")).isNotEmpty();
    }


    @Test
    @DisplayName("받은 ETag 로 다시 물으면 본문 없이 304 이고 보호 머리글이 그대로다")
    void revalidatingWithEtagReturns304WithoutBodyKeepingProtectiveHeaders() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/index.html", HTML, Instant.now());
        String etag = header(file(conversation, "a/index.html"), "ETag");

        HttpResponse<String> response = file(conversation, "a/index.html", dad, "If-None-Match", etag);

        assertThat(response.statusCode()).isEqualTo(304);
        assertThat(response.body()).isEmpty();
        assertThat(header(response, "ETag")).isEqualTo(etag);
        assertThat(header(response, "Cache-Control")).isEqualTo("private, no-cache");
        assertThat(header(response, "Content-Security-Policy")).isEqualTo(CSP);
        assertThat(header(response, "X-Content-Type-Options")).isEqualTo("nosniff");
    }


    @Test
    @DisplayName("받은 Last Modified 로 다시 물으면 304 다")
    void revalidatingWithLastModifiedReturns304() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/index.html", HTML, Instant.now());
        String modified = header(file(conversation, "a/index.html"), "Last-Modified");

        HttpResponse<String> response = file(conversation, "a/index.html", dad, "If-Modified-Since", modified);

        assertThat(response.statusCode()).isEqualTo(304);
        assertThat(response.body()).isEmpty();
    }


    @Test
    @DisplayName("파일이 바뀐 뒤 옛 ETag 로 물으면 200 과 새 본문이다")
    void oldEtagAfterFileChangeReturns200WithNewBody() throws Exception {
        Conversation conversation = freshRoom(dad);
        Instant first = Instant.now().minus(Duration.ofMinutes(5));
        writeAt(conversation.id(), "a/index.html", HTML, first);
        String oldEtag = header(file(conversation, "a/index.html"), "ETag");
        writeAt(conversation.id(), "a/index.html", "<p>고친 본문</p>", first.plus(Duration.ofMinutes(1)));

        HttpResponse<String> response = file(conversation, "a/index.html", dad, "If-None-Match", oldEtag);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("<p>고친 본문</p>");
        assertThat(header(response, "ETag")).isNotEqualTo(oldEtag);
    }


    @Test
    @DisplayName("If None Match 가 있으면 If Modified Since 는 보지 않는다")
    void ignoresIfModifiedSinceWhenIfNoneMatchPresent() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/index.html", HTML, Instant.now().minus(Duration.ofMinutes(5)));
        String future = DateTimeFormatter.RFC_1123_DATE_TIME.format(
            ZonedDateTime.now(ZoneOffset.UTC).plusDays(1));

        HttpResponse<String> response = file(conversation, "a/index.html", dad, "If-None-Match", "\"other\"", "If-Modified-Since", future);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(HTML);
    }


    @Test
    @DisplayName("다른 사용자가 맞는 ETag 를 보내도 CONVERSATION NOT FOUND 다")
    void otherUserWithMatchingEtagIsConversationNotFound() throws Exception {
        Conversation conversation = freshRoom(dad);
        writeAt(conversation.id(), "a/index.html", HTML, Instant.now());
        String etag = header(file(conversation, "a/index.html"), "ETag");
        CurrentUser kid = member("artifact-kid@example.com");
        agentOf(kid, "kid");

        HttpResponse<String> response = file(conversation, "a/index.html", kid, "If-None-Match", etag);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(code(response)).isEqualTo("CONVERSATION_NOT_FOUND");
    }


    @Test
    @DisplayName("보관 기간이 지나 지운 HTML 은 행에 지운 시각이 남고 410 이다")
    void expiredDeletedHtmlRecordsDeletionTimeAndReturns410() throws Exception {
        Conversation conversation = freshRoom(dad);
        stub().beforeAwait(() -> writeDuringTurn(conversation.id(), "a/index.html", HTML));
        chat.send(dad, conversation.id(), "만들어 줘", null);
        Path html = root.resolve(String.valueOf(conversation.id())).resolve("a").resolve("index.html");
        Files.setLastModifiedTime(html, FileTime.from(Instant.now().minus(Duration.ofDays(31))));

        int removed = cleaner.cleanExpired(futureNow());

        assertThat(removed).isEqualTo(1);
        assertThat(Files.exists(html)).isFalse();
        assertThat(resultRows())
            .singleElement()
            .satisfies(row -> assertThat(row.deletedAt()).isNotNull());
        HttpResponse<String> response = file(conversation, "a/index.html");
        assertThat(response.statusCode()).isEqualTo(410);
        assertThat(code(response)).isEqualTo("ARTIFACT_GONE");
        assertThat(answerArtifacts(conversation))
            .containsExactly(List.of("a/index.html", String.valueOf(htmlBytes()), "true"));
    }


    @Test
    @DisplayName("지운 뒤 지운 표시가 실패해도 같은 정리의 대조가 행에 지운 시각을 적는다")
    void reconcileMarksRowWhenFirstMarkFailsInSameRun() throws Exception {
        Conversation conversation = freshRoom(dad);
        stub().beforeAwait(() -> writeDuringTurn(conversation.id(), "a/index.html", HTML));
        chat.send(dad, conversation.id(), "만들어 줘", null);
        Path html = htmlPath(conversation, "a/index.html");
        Files.setLastModifiedTime(html, FileTime.from(Instant.now().minus(Duration.ofDays(40))));
        ArtifactCleaner failingOnce = cleanerWith(new FailingOnceWriter(artifactRows, artifactWriter));

        int removed = failingOnce.cleanExpired(futureNow());

        assertThat(removed).isEqualTo(1);
        assertThat(Files.exists(html)).isFalse();
        assertThat(resultRows())
            .singleElement()
            .satisfies(row -> assertThat(row.deletedAt()).isNotNull());
        HttpResponse<String> response = file(conversation, "a/index.html");
        assertThat(response.statusCode()).isEqualTo(410);
        assertThat(code(response)).isEqualTo("ARTIFACT_GONE");
        assertThat(answerArtifacts(conversation))
            .containsExactly(List.of("a/index.html", String.valueOf(htmlBytes()), "true"));
    }


    @Test
    @DisplayName("대화 폴더째 없으면 루트가 정상이 아닌 것으로 보고 행에 지운 시각을 적지 않는다")
    void reconcileLeavesRowsWhenConversationFolderIsMissing() throws Exception {
        Conversation conversation = freshRoom(dad);
        stub().beforeAwait(() -> writeDuringTurn(conversation.id(), "a/index.html", HTML));
        chat.send(dad, conversation.id(), "만들어 줘", null);
        Path folder = root.resolve(String.valueOf(conversation.id()));
        Files.delete(htmlPath(conversation, "a/index.html"));
        Files.delete(folder.resolve("a"));
        Files.delete(folder);

        cleaner.cleanExpired(futureNow());

        assertThat(resultRows())
            .singleElement()
            .satisfies(row -> assertThat(row.deletedAt()).isNull());
    }


    @Test
    @DisplayName("파일이 없는데 행이 살아 있으면 정리가 행에 지운 시각을 적고 410 이다")
    void reconcileMarksRowWhoseFileIsAlreadyGone() throws Exception {
        Conversation conversation = freshRoom(dad);
        stub().beforeAwait(() -> writeDuringTurn(conversation.id(), "a/index.html", HTML));
        chat.send(dad, conversation.id(), "만들어 줘", null);
        Files.delete(htmlPath(conversation, "a/index.html"));

        cleaner.cleanExpired(futureNow());

        assertThat(resultRows())
            .singleElement()
            .satisfies(row -> assertThat(row.deletedAt()).isNotNull());
        HttpResponse<String> response = file(conversation, "a/index.html");
        assertThat(response.statusCode()).isEqualTo(410);
        assertThat(code(response)).isEqualTo("ARTIFACT_GONE");
    }


    @Test
    @DisplayName("지운 표시는 기간 시작 전에 만든 행에만 적고 같은 경로의 새 행은 비워 둔다")
    void reconcileMarksOnlyRowsCreatedBeforeCutoff() throws Exception {
        Conversation conversation = freshRoom(dad);
        List<ChatArtifact> rows = twoRowsOnSamePath(conversation);
        Files.delete(htmlPath(conversation, "a/index.html"));
        Instant now = nowPlacingCutoffAfter(rows.get(0));
        Instant cutoff = now.minus(Duration.ofDays(properties.retentionDays()));
        assertThat(rows.get(1).createdAt()).as("둘째 행은 기간 시작 뒤에 만들었다").isAfter(cutoff);

        cleaner.cleanExpired(now);

        List<ChatArtifact> after = artifactRows.findByMessageIdInOrderByIdAsc(
            rows.stream().map(ChatArtifact::messageId).toList());
        assertThat(after).hasSize(2);
        assertThat(after.get(0).deletedAt()).as("첫 행").isNotNull();
        assertThat(after.get(1).deletedAt()).as("둘째 행").isNull();
    }


    @Test
    @DisplayName("같은 경로에 파일이 있으면 정리가 어느 행에도 지운 시각을 적지 않는다")
    void reconcileLeavesRowsWhenFileStillExists() throws Exception {
        Conversation conversation = freshRoom(dad);
        List<ChatArtifact> rows = twoRowsOnSamePath(conversation);
        Path html = htmlPath(conversation, "a/index.html");
        Instant now = nowPlacingCutoffAfter(rows.get(0));
        Instant cutoff = now.minus(Duration.ofDays(properties.retentionDays()));
        assertThat(rows.get(1).createdAt()).as("둘째 행은 기간 시작 뒤에 만들었다").isAfter(cutoff);
        assertThat(Files.getLastModifiedTime(html).toInstant())
            .as("파일은 기간 시작 뒤에 바뀌었다")
            .isAfter(cutoff);

        cleaner.cleanExpired(now);

        assertThat(Files.exists(html)).isTrue();
        assertThat(artifactRows.findByMessageIdInOrderByIdAsc(
            rows.stream().map(ChatArtifact::messageId).toList()))
                .hasSize(2)
                .allSatisfy(row -> assertThat(row.deletedAt()).isNull());
    }


    @Test
    @DisplayName("대조의 한 건이 실패해도 나머지를 맞추고 다음 정리가 실패한 행을 맞춘다")
    void reconcileContinuesAfterOneFailureAndRetriesNextRun() throws Exception {
        Conversation first = freshRoom(dad);
        stub().beforeAwait(() -> writeDuringTurn(first.id(), "a/index.html", HTML));
        chat.send(dad, first.id(), "만들어 줘", null);
        Conversation second = freshRoom(dad);
        stub().beforeAwait(() -> writeDuringTurn(second.id(), "b/index.html", HTML));
        chat.send(dad, second.id(), "만들어 줘", null);
        Files.delete(htmlPath(first, "a/index.html"));
        Files.delete(htmlPath(second, "b/index.html"));
        ArtifactCleaner failingOnce = cleanerWith(new FailingOnceWriter(artifactRows, artifactWriter));

        failingOnce.cleanExpired(futureNow());

        assertThat(resultRows())
            .hasSize(2)
            .filteredOn(row -> row.deletedAt() != null)
            .as("실패하지 않은 한 행만 적혔다")
            .hasSize(1);

        failingOnce.cleanExpired(futureNow());

        assertThat(resultRows())
            .hasSize(2)
            .allSatisfy(row -> assertThat(row.deletedAt()).isNotNull());
    }


    /** 대화 결과물 행이다. 자동 보관이 만든 보관 사본 행은 정리의 대상이 아니라 뺀다. */
    private List<ChatArtifact> resultRows() {
        return artifactRows.findAll().stream().filter(row -> !row.isVaulted()).toList();
    }


    /** 행의 {@code createdAt} 이 지금이라 기간 시작이 그보다 늦도록 보관 기간보다 하루 뒤를 정리 시각으로 쓴다. */
    private Instant futureNow() {
        return Instant.now().plus(Duration.ofDays(properties.retentionDays() + 1L));
    }


    /** 기간 시작이 그 행의 {@code createdAt} 보다 1ms 뒤에 오는 정리 시각이다. */
    private Instant nowPlacingCutoffAfter(ChatArtifact row) {
        return row.createdAt().plusMillis(1).plus(Duration.ofDays(properties.retentionDays()));
    }


    /** 두 turn 이 같은 경로를 써 행이 둘인 상태를 만든다. 반환은 id 순서다. */
    private List<ChatArtifact> twoRowsOnSamePath(Conversation conversation) {
        stub().beforeAwait(() -> writeDuringTurn(conversation.id(), "a/index.html", HTML));
        chat.send(dad, conversation.id(), "만들어 줘", null);
        chat.send(dad, conversation.id(), "고쳐 줘", null);
        List<ChatArtifact> rows = artifactRows.findByMessageIdInOrderByIdAsc(assistantMessageIds(conversation.id()));
        assertThat(rows).extracting(ChatArtifact::path).containsExactly("a/index.html", "a/index.html");
        return rows;
    }


    private Path htmlPath(Conversation conversation, String relativePath) {
        return root.resolve(String.valueOf(conversation.id())).resolve(relativePath);
    }


    private ArtifactCleaner cleanerWith(ChatArtifactWriter writer) {
        return new ArtifactCleaner(store, writer, properties, clock);
    }


    /**
     * 첫 지운 표시만 던지는 writer 다.
     *
     * <p>던지지 않는 호출은 Spring 빈에 넘긴다. {@code super} 를 부르면 프록시를 거치지 않아 조건부 update 에
     * 트랜잭션이 없다.
     */
    static class FailingOnceWriter extends ChatArtifactWriter {

        private final ChatArtifactWriter delegate;
        private final AtomicBoolean failed = new AtomicBoolean();


        FailingOnceWriter(ChatArtifactRepository repository, ChatArtifactWriter delegate) {
            super(repository, null, null);
            this.delegate = delegate;
        }


        @Override
        public int markDeleted(Long conversationId, String path, Instant now, Instant createdBefore) {
            if (failed.compareAndSet(false, true)) {
                throw new IllegalStateException("첫 지운 표시를 일부러 실패시킨다");
            }
            return delegate.markDeleted(conversationId, path, now, createdBefore);
        }


        @Override
        public List<ChatArtifact> activeCreatedBefore(Instant createdBefore) {
            return delegate.activeCreatedBefore(createdBefore);
        }
    }


    /** 대화 이력의 답마다 붙은 결과물을 {@code [path, byteSize, deleted]} 로 모은다. */
    private List<List<String>> answerArtifacts(Conversation conversation) throws Exception {
        HttpResponse<String> response = get("/api/v1/chat/conversations/" + conversation.publicId() + "/messages/page");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        List<List<String>> rows = new ArrayList<>();
        for (JsonNode message : json.readTree(response.body()).path("messages")) {
            if (!"ASSISTANT".equals(message.path("role").asString())) {
                assertThat(message.path("artifacts").isEmpty())
                    .as("사용자 메시지에는 결과물이 없다")
                    .isTrue();
                continue;
            }
            for (JsonNode artifact : message.path("artifacts")) {
                rows.add(List.of(
                    artifact.path("path").asString(),
                    String.valueOf(artifact.path("byteSize").asLong()),
                    String.valueOf(artifact.path("deleted").asBoolean())));
            }
        }
        return rows;
    }


    private static int htmlBytes() {
        return HTML.getBytes(StandardCharsets.UTF_8).length;
    }


    private List<Long> assistantMessageIds(Long conversationId) {
        return messages.findByConversationIdOrderByIdAsc(conversationId).stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT)
            .map(ChatMessage::id)
            .toList();
    }


    /**
     * turn 이 도는 사이 에이전트가 쓴 것처럼 파일을 둔다.
     *
     * <p>수정 시각을 지금으로 못 박는다. 커널의 파일 시각은 JVM 의 시계보다 조금 늦게 갈 수 있어, 그대로 두면 turn
     * 시작보다 앞선 시각이 찍혀 검사가 흔들린다.
     */
    private void writeDuringTurn(Long conversationId, String relativePath, String content) {
        try {
            writeAt(conversationId, relativePath, content, Instant.now());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    private void writeAt(Long conversationId, String relativePath, String content, Instant modified)
        throws IOException {
        Path file = root.resolve(String.valueOf(conversationId)).resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        Files.setLastModifiedTime(file, FileTime.from(modified));
    }


    private HttpResponse<String> file(Conversation conversation, String relativePath) throws Exception {
        return file(conversation, relativePath, dad);
    }


    /** 보내는 사용자와 요청 머리글(이름, 값 순서의 쌍)을 정해 파일을 받는다. */
    private HttpResponse<String> file(
        Conversation conversation, String relativePath, CurrentUser sender, String... headers) throws Exception {
        String encoded = StreamSupport.stream(Path.of(relativePath).spliterator(), false)
            .map(segment -> URLEncoder.encode(segment.toString(), StandardCharsets.UTF_8))
            .reduce((left, right) -> left + "/" + right)
            .orElseThrow();
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
            + "/api/v1/chat/conversations/" + conversation.publicId() + "/files/" + encoded))
            .header("Authorization", "Bearer " + jwt(sender))
            .GET();
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return ChatResponseContract.check(client.send(request.build(), HttpResponse.BodyHandlers.ofString()));
    }


    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + jwt(dad))
            .GET()
            .build();
        return ChatResponseContract.check(client.send(request, HttpResponse.BodyHandlers.ofString()));
    }


    private HttpResponse<String> post(String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + jwt(dad))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return ChatResponseContract.check(client.send(request, HttpResponse.BodyHandlers.ofString()));
    }


    private static String header(HttpResponse<String> response, String name) {
        return response.headers().firstValue(name).orElse("");
    }


    private String code(HttpResponse<String> response) {
        return json.readTree(response.body()).path("code").asString();
    }


    private String jwt(CurrentUser user) {
        Instant now = Instant.now();
        return Jwts.builder()
            .subject(user.email())
            .claim("name", user.displayName())
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(600)))
            .signWith(Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8)))
            .compact();
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    private static HermesRunResult completed(String runId, String output) {
        return HermesRunResult.of(runId, "sess-" + runId, "completed", output, "m", "p", TokenUsage.empty());
    }


    private CurrentUser member(String email) {
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private void agentOf(CurrentUser owner, String code) {
        Agent agent = Agent.of(
            code,
            code,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id());
        primaries.make(owner, agents.save(agent));
    }


    /** 링크를 만드는 테스트가 남긴 것이 저장 root 를 함께 쓰는 다른 테스트 클래스에 걸리지 않게 비운다. */
    @AfterEach
    void tearDown() throws IOException {
        deleteTree(root);
    }


    private static void deleteTree(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(path)) {
            for (Path each : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(each);
            }
        }
    }


    /** PNG 머리 바이트 뒤에 `filler` 값을 채운 테스트용 그림이다. */
    private static byte[] png(int filler) {
        byte[] bytes = new byte[128];
        Arrays.fill(bytes, (byte)filler);
        byte[] magic = {(byte)0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(magic, 0, bytes, 0, magic.length);
        return bytes;
    }


    /**
     * 이 사용자의 기본 대화를 새로 하나 둔다. 사람이 보낼 수 있는 대화는 기본 대화뿐이고, 기본 대화는 번호가 가장 큰 것을 쓰므로
     * 부를 때마다 앞 대화와 섞이지 않는 새 대화가 된다.
     */
    private Conversation freshRoom(CurrentUser user) {
        Conversation room = chat.openRoom(user);
        return conversations.save(Conversation.startedForRoom(user.id(), "", room.agentId(), Instant.now()));
    }
}
