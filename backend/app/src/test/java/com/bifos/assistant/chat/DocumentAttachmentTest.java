package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.ChatResponseContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.application.dto.AgentInput;
import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 대화의 문서 첨부(PDF, DOCX, MD, TXT)를 실제 HTTP 와 서비스로 확인한다(docs/features/connectors/career-evidence/design.md 의
 * 「대화 문서 첨부」).
 */
@BackendIntegrationTest
class DocumentAttachmentTest {

    private static final String JWT_SECRET = "test-secret-test-secret-test-secret-test-secret";
    private static final String EMAIL = "document-owner@example.com";
    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG = "not really a png".getBytes(StandardCharsets.UTF_8);

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatAttachmentRepository attachments;

    @Autowired
    AttachmentProperties properties;

    @Autowired
    AttachmentService service;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser user;
    private CurrentUser owner;
    private Long conversationId;
    private UUID conversationPublicId;


    @BeforeEach
    void setUp() throws IOException {
        attachments.deleteAll();
        deleteTree(Path.of(properties.root()).toAbsolutePath());
        user = users.findByEmail(EMAIL).orElseGet(() -> users.save(AppUser.of(EMAIL, "문서 주인", 1L, UserRole.MEMBER)));
        owner = new CurrentUser(user.id(), EMAIL, "문서 주인", 1L, UserRole.MEMBER);
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "문서 대화", null, Instant.now()));
        conversationId = conversation.id();
        conversationPublicId = conversation.publicId();
    }


    @Test
    @DisplayName("문서 형식을 확장자로 받고, 브라우저가 MD 와 CSV 를 빈 형식이나 text/plain 으로 보내도 받는다")
    void acceptsDocumentFormats() throws Exception {
        assertThat(upload("이력서.pdf", "application/pdf", PDF).statusCode()).isEqualTo(200);
        assertThat(upload("경력.docx", "application/octet-stream", docx()).statusCode()).isEqualTo(200);
        assertThat(upload("notes.md", "", "# 경력".getBytes(StandardCharsets.UTF_8)).statusCode()).isEqualTo(200);
        assertThat(upload("memo.txt", "text/plain", "메모".getBytes(StandardCharsets.UTF_8)).statusCode()).isEqualTo(200);
        assertThat(upload("발표.pptx", "application/octet-stream",
            zip(List.of("[Content_Types].xml", "ppt/presentation.xml"))).statusCode()).isEqualTo(200);
        assertThat(upload("지출표.xlsx", "", zip(List.of("[Content_Types].xml", "xl/workbook.xml"))).statusCode()).isEqualTo(200);
        assertThat(upload("거래.csv", "text/plain", "날짜,금액".getBytes(StandardCharsets.UTF_8)).statusCode()).isEqualTo(200);

        assertThat(attachments.findByConversationIdOrderByIdAsc(conversationId))
            .extracting(ChatAttachment::contentType)
            .containsExactly(
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "text/markdown",
                "text/plain",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "text/csv");
        assertThat(attachments.findByConversationIdOrderByIdAsc(conversationId))
            .extracting(ChatAttachment::storedName)
            .allSatisfy(stored -> assertThat(stored).matches("\\d+\\.(pdf|docx|md|txt|pptx|xlsx|csv)"));
        assertThat(attachments.findByConversationIdOrderByIdAsc(conversationId))
            .allSatisfy(row -> assertThat(conversationDirectory().resolve(row.storedName())).exists())
            .allSatisfy(row -> assertThat(conversationDirectory().resolve(row.id() + ".small.jpg")).doesNotExist());
    }


    @Test
    @DisplayName("엑셀의 기본 CSV 저장(CP949)을 올리면 UTF-8 로 바꿔 저장하고 크기도 바꾼 본문으로 적는다")
    void storesCp949CsvAsUtf8() throws Exception {
        String text = "날짜,금액\n2026-11-02,6400\n";
        assertThat(upload("거래.csv", "application/vnd.ms-excel", text.getBytes(Charset.forName("x-windows-949"))).statusCode())
            .isEqualTo(200);

        ChatAttachment row = attachments.findByConversationIdOrderByIdAsc(conversationId).getFirst();
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        assertThat(row.contentType()).isEqualTo("text/csv");
        assertThat(row.byteSize()).isEqualTo(utf8.length);
        assertThat(Files.readAllBytes(conversationDirectory().resolve(row.storedName()))).isEqualTo(utf8);
    }


    @Test
    @DisplayName("상한 안의 CP949 CSV 라도 UTF-8 로 바꾼 본문이 상한을 넘으면 행과 파일 없이 거절한다")
    void rejectsCsvThatOutgrowsTheLimitAfterConversion() throws Exception {
        // 「가」 는 CP949 로 2바이트, UTF-8 로 3바이트다. 올린 본문은 상한과 같고 바꾼 본문은 1.5배다
        byte[] body = "가".repeat(Math.toIntExact(properties.maxBytes() / 2)).getBytes(Charset.forName("x-windows-949"));
        assertThat((long)body.length).isEqualTo(properties.maxBytes());

        HttpResponse<String> response = upload("큰표.csv", "text/csv", body);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(json.readTree(response.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(attachments.findByConversationIdOrderByIdAsc(conversationId)).isEmpty();
    }


    @Test
    @DisplayName("일반 ZIP 을 .docx 로, 지원하지 않는 형식을 올리면 행과 파일 없이 거절한다")
    void rejectsWrongDocumentsWithoutRowsOrFiles() throws Exception {
        for (HttpResponse<String> response : List.of(
            upload("plain.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", zip(List.of("a.txt"))),
            upload("renamed.xlsx", "application/octet-stream", docx()),
            upload("old.xls", "application/vnd.ms-excel", PDF),
            upload("문서.hwp", "application/x-hwp", PDF),
            upload("fake.pdf", "application/pdf", "<html></html>".getBytes(StandardCharsets.UTF_8)),
            upload("setup.exe", "application/octet-stream", PDF),
            upload("old.doc", "application/msword", PDF))) {
            assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
            assertThat(json.readTree(response.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        }
        assertThat(attachments.findByConversationIdOrderByIdAsc(conversationId)).isEmpty();
        assertThat(conversationDirectory()).satisfiesAnyOf(
            directory -> assertThat(directory).doesNotExist(),
            directory -> assertThat(directory).isEmptyDirectory());
    }


    @Test
    @DisplayName("문서를 내려받으면 attachment 와 nosniff 머리가 붙고 사진은 지금 그대로다")
    void documentDownloadIsAnAttachment() throws Exception {
        long document = json.readTree(upload("이력서.pdf", "application/pdf", PDF).body()).path("id").asLong();
        long photo = json.readTree(upload("photo.png", "image/png", PNG).body()).path("id").asLong();

        HttpResponse<byte[]> pdf = download(document);
        assertThat(pdf.statusCode()).isEqualTo(200);
        assertThat(pdf.body()).isEqualTo(PDF);
        assertThat(pdf.headers().firstValue("Content-Type")).contains("application/pdf");
        assertThat(pdf.headers().firstValue("Content-Disposition").orElseThrow()).startsWith("attachment;").contains("filename*=UTF-8''");
        assertThat(pdf.headers().firstValue("X-Content-Type-Options")).contains("nosniff");

        HttpResponse<byte[]> image = download(photo);
        assertThat(image.headers().firstValue("Content-Disposition")).isEmpty();
    }


    @Test
    @DisplayName("남의 대화에는 문서를 올리지 못하고, 문서와 사진은 한 번에 보낼 장수 상한을 함께 센다")
    void documentsShareOwnershipAndLimit() {
        AppUser stranger = users.findByEmail("document-stranger@example.com")
            .orElseGet(() -> users.save(AppUser.of("document-stranger@example.com", "남", 1L, UserRole.MEMBER)));
        Long theirs = conversations.save(Conversation.startedBy(stranger.id(), "남의 대화", null, Instant.now())).id();
        assertThatThrownBy(() -> uploadDirect(theirs, "a.pdf", PDF)).isInstanceOf(ApiException.class);

        for (int i = 0; i < properties.maxFiles() - 1; i++) {
            uploadDirect(conversationId, "doc" + i + ".txt", "x".getBytes(StandardCharsets.UTF_8));
        }
        service.upload(owner, conversationId, "photo.png", "image/png", PNG.length, () -> new ByteArrayInputStream(PNG));
        assertThatThrownBy(() -> uploadDirect(conversationId, "over.pdf", PDF))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }


    @Test
    @DisplayName("실행 입력은 문서 구역에 경로와 형식을 적고 사진 순번은 문서 때문에 바뀌지 않는다")
    void agentInputListsDocumentsSeparately() {
        ChatAttachment document = uploadDirect(conversationId, "이력서.pdf", PDF);
        ChatAttachment expired = uploadDirect(conversationId, "옛 메모.md", "# 옛".getBytes(StandardCharsets.UTF_8));
        ChatAttachment photo = service.upload(owner, conversationId, "photo.png", "image/png", PNG.length, () -> new ByteArrayInputStream(PNG));
        service.attach(9901L, conversationId, List.of(document.id(), expired.id(), photo.id()));
        jdbc.update("update chat_attachment set expires_at = ? where id = ?", Timestamp.from(Instant.now().minusSeconds(60)), expired.id());

        AgentInput input = service.agentInput(conversationId, service.allOf(conversationId), "질문");

        String directory = AttachmentStore.agentConversationDirectory(properties.agentRoot(), user.id(), conversationId);
        assertThat(input.text())
            .contains("[이 대화의 문서 참조]")
            .contains("- 1번째 문서: attachment_id=" + document.id() + ", 파일=" + directory + "/" + document.storedName() + " (올린 이름: 이력서.pdf, 형식: PDF)")
            .contains("- 2번째 문서 [보관 종료] (올린 이름: 옛 메모.md, 형식: MD)")
            .contains("셸이나 파일 도구")
            .contains("- 1번째 사진: attachment_id=" + photo.id())
            .endsWith("질문");
        assertThat(input.text().indexOf("[이 대화의 사진 참조]")).isLessThan(input.text().indexOf("[이 대화의 문서 참조]"));
        assertThat(service.orderInConversation(conversationId)).containsOnlyKeys(photo.id());
    }


    @Test
    @DisplayName("문서만 보낸 대화의 실행 입력에는 사진 구역과 원본 조회 안내가 없다")
    void documentOnlyInputHasNoPhotoSection() {
        ChatAttachment document = uploadDirect(conversationId, "memo.txt", "메모".getBytes(StandardCharsets.UTF_8));
        service.attach(9902L, conversationId, List.of(document.id()));

        AgentInput input = service.agentInput(conversationId, List.of(document), "질문");

        assertThat(input.text()).startsWith("[이 대화의 문서 참조]").doesNotContain("[이 대화의 사진 참조]", "attachment_inspect");
        assertThat(input.images()).isEmpty();
        assertThat(service.inspectable(attachments.findById(document.id()).orElseThrow())).isFalse();
    }


    private ChatAttachment uploadDirect(Long conversation, String name, byte[] body) {
        return service.upload(owner, conversation, name, "application/octet-stream", body.length, () -> new ByteArrayInputStream(body));
    }


    private HttpResponse<String> upload(String filename, String contentType, byte[] content) throws Exception {
        String boundary = "document-boundary-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream(content.length + 512);
        body.write(("--" + boundary + "\r\n"
            + "Content-Disposition: form-data; name=\"file\"; filename*=UTF-8''" + URLEncoder.encode(filename, StandardCharsets.UTF_8)
            + "; filename=\"" + filename + "\"\r\n"
            + (contentType.isEmpty() ? "" : "Content-Type: " + contentType + "\r\n") + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(content);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create(attachmentsUrl()))
            .header("Authorization", "Bearer " + jwt())
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
            .build();
        return ChatResponseContract.check(client.send(request, HttpResponse.BodyHandlers.ofString()));
    }


    private HttpResponse<byte[]> download(long attachmentId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(attachmentsUrl() + "/" + attachmentId))
            .header("Authorization", "Bearer " + jwt())
            .GET()
            .build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }


    private String attachmentsUrl() {
        return "http://localhost:" + port + "/api/v1/chat/conversations/" + conversationPublicId + "/attachments";
    }


    private Path conversationDirectory() {
        return Path.of(properties.root()).toAbsolutePath()
            .resolve("users")
            .resolve(AttachmentStore.userDirectoryKey(user.id()))
            .resolve(conversationId.toString());
    }


    private static byte[] docx() throws IOException {
        return zip(List.of("[Content_Types].xml", "word/document.xml"));
    }


    private static byte[] zip(List<String> names) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("<x/>".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }


    private String jwt() {
        Instant now = Instant.now();
        return Jwts.builder()
            .subject(user.email())
            .claim("name", user.displayName())
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(600)))
            .signWith(Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8)))
            .compact();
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
}
