package com.bifos.assistant.browser.service.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserFileLink.Done;
import com.bifos.assistant.browser.domain.BrowserFileLink.Latest;
import com.bifos.assistant.browser.domain.BrowserFileLink.ReceivedFile;
import com.bifos.assistant.browser.domain.BrowserFileLink.Reply;
import com.bifos.assistant.browser.domain.BrowserFileLink.Unsupported;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 브라우저 서비스의 파일 응답 검증과 조각 모으기다. */
class BrowserServiceFilesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Target TARGET = new Target(new BrowserRef("container-a"), 7L);

    private final BrowserServiceClient client = mock(BrowserServiceClient.class);
    private final BrowserServiceFiles files = new BrowserServiceFiles(client);


    @Test
    @DisplayName("받은 파일의 이름과 크기, 남은 수를 돌려주고 로그 글에는 이름이 나오지 않는다")
    void readsLatest() {
        answer(ServiceOperation.FILE_LATEST, "{\"file\":{\"id\":\"a1\",\"name\":\"증명서.pdf\",\"size\":7,\"secondsAgo\":42,\"earlier\":true},\"downloading\":false,\"remaining\":2,\"conversation\":\"7\",\"others\":1}");

        Latest latest = done(files.latest(TARGET));

        assertThat(latest.file()).contains(new ReceivedFile("a1", "증명서.pdf", 7, 42, true));
        assertThat(latest.remaining()).isEqualTo(2);
        assertThat(latest.others()).isEqualTo(1);
        assertThat(latest.toString()).doesNotContain("증명서");
    }


    @Test
    @DisplayName("받는 중이면 파일 없이 받는 중이라고 답한다")
    void readsDownloading() {
        answer(ServiceOperation.FILE_LATEST, "{\"conversation\":\"7\",\"file\":null,\"downloading\":true,\"remaining\":0,\"others\":3}");

        assertThat(done(files.latest(TARGET))).isEqualTo(new Latest(Optional.empty(), true, 0, 3));
    }


    @ParameterizedTest
    @ValueSource(strings = {"{}", "{'conversation':'7','downloading':false,'remaining':0,'others':0}",
        "{'conversation':'7','file':{'id':'','name':'a.pdf','size':1,'secondsAgo':1,'earlier':false},'downloading':false,'remaining':0,'others':0}",
        "{'conversation':'7','file':{'id':'a','name':'a.pdf','size':0,'secondsAgo':1,'earlier':false},'downloading':false,'remaining':0,'others':0}",
        "{'conversation':'7','file':{'id':'a','name':'a.pdf','size':1},'downloading':false,'remaining':0,'others':0}",
        "{'conversation':'7','file':null,'downloading':false,'remaining':0}"})
    @DisplayName("모양이 틀린 답을 파일이 없는 것으로 보지 않고 실패로 끝낸다")
    void refusesMalformedLatest(String reply) {
        answer(ServiceOperation.FILE_LATEST, reply.replace('\'', '"'));

        assertThatThrownBy(() -> files.latest(TARGET)).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("파일 동작마다 대화 번호를 보내고, 대화를 가리지 않는 앞 이미지나 다른 대화의 답이면 그 파일을 쓰지 않는다")
    void bindsEveryCallToConversation() {
        String file = "'file':{'id':'a1','name':'a.pdf','size':1,'secondsAgo':1,'earlier':false},'downloading':false,'remaining':0,'others':0}";
        for (String reply : List.of("{" + file, "{'conversation':'8'," + file, "{'conversation':null," + file)) {
            answer(ServiceOperation.FILE_LATEST, reply.replace('\'', '"'));
            assertThatThrownBy(() -> files.latest(TARGET)).as(reply).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> files.named(TARGET, "a.pdf")).as(reply).isInstanceOf(IllegalStateException.class);
        }
        ReceivedFile received = new ReceivedFile("a1", "a.pdf", 1, 1, false);
        when(call(ServiceOperation.FILE_READ)).thenReturn(part(1, new byte[] {1}));
        when(call(ServiceOperation.FILE_REMOVE)).thenReturn(new ServiceReply.Ok(JSON.createObjectNode().put("removed", true)));
        files.read(TARGET, received);
        files.remove(TARGET, received);

        ArgumentCaptor<byte[]> bodies = ArgumentCaptor.forClass(byte[].class);
        verify(client, times(8)).call(any(), eq(TARGET.browser()), any(), anyBoolean(), any(), bodies.capture());
        assertThat(bodies.getAllValues()).allSatisfy(body -> assertThat(JSON.readTree(body).path("conversation").asString()).isEqualTo("7"));
    }


    @Test
    @DisplayName("어느 대화의 일인지 모르면 브라우저에 묻지 않고 실패한다")
    void refusesWithoutConversation() {
        Target unknown = TARGET.of(null);

        assertThatThrownBy(() -> files.latest(unknown)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(client);
    }


    @Test
    @DisplayName("조각을 차례로 읽어 원본과 같은 파일 하나로 모은다")
    void joinsParts() {
        byte[] whole = {1, 2, 3, 4, 5};
        when(call(ServiceOperation.FILE_READ)).thenAnswer(invocation -> {
            int offset = JSON.readTree((byte[])invocation.getArgument(5)).path("offset").asInt();
            return part(whole.length, Arrays.copyOfRange(whole, offset, Math.min(offset + 2, whole.length)));
        });

        assertThat(done(files.read(TARGET, new ReceivedFile("a1", "a.pdf", whole.length, 1, false)))).isEqualTo(whole);
    }


    @Test
    @DisplayName("읽는 사이 크기가 바뀌었거나 빈 조각이 오면 섞인 파일을 만들지 않고 실패한다")
    void refusesChangedFile() {
        ReceivedFile file = new ReceivedFile("a1", "a.pdf", 5, 1, false);
        when(call(ServiceOperation.FILE_READ)).thenReturn(part(6, new byte[] {1, 2}), part(5, new byte[0]), part(5, new byte[6]), ServiceReply.UNREACHABLE);

        for (int attempt = 0; attempt < 4; attempt++) {
            assertThatThrownBy(() -> files.read(TARGET, file)).as("답 " + attempt).isInstanceOf(IllegalStateException.class);
        }
    }


    @Test
    @DisplayName("받은 파일 동작이 없는 브라우저면 읽지 못한 것과 구분해 지원하지 않는다고 답하고, 그 밖의 거절은 실패로 끝낸다")
    void tellsUnsupportedFromFailure() {
        ReceivedFile file = new ReceivedFile("a1", "a.pdf", 1, 1, false);
        when(client.call(any(), eq(TARGET.browser()), any(), anyBoolean(), any(), any()))
            .thenReturn(new ServiceReply.Failed("unknown_operation", JSON.createObjectNode()));
        assertThat(files.latest(TARGET)).isEqualTo(new Unsupported<>());
        assertThat(files.named(TARGET, "a.pdf")).isEqualTo(new Unsupported<>());
        assertThat(files.read(TARGET, file)).isEqualTo(new Unsupported<>());
        assertThat(files.remove(TARGET, file)).isEqualTo(new Unsupported<>());

        when(client.call(any(), eq(TARGET.browser()), any(), anyBoolean(), any(), any()))
            .thenReturn(new ServiceReply.Failed("timeout", JSON.createObjectNode()));
        assertThatThrownBy(() -> files.latest(TARGET)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> files.read(TARGET, file)).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("올릴 파일은 조각으로 나눠 차례로 보내고 원본과 같은 바이트가 된다. 로그 글에는 이름이 없다")
    void putsPartsInOrder() {
        byte[] whole = new byte[512 * 1024 * 2 + 3];
        Arrays.fill(whole, (byte)7);
        whole[whole.length - 1] = 9;
        UploadFile file = UploadFile.of("모임 안내.pdf", "application/pdf", whole);
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        when(call(ServiceOperation.FILE_PUT)).thenAnswer(invocation -> {
            JsonNode body = JSON.readTree((byte[])invocation.getArgument(5));
            assertThat(body.path("conversation").asString()).isEqualTo("7");
            assertThat(body.path("id").asString()).isEqualTo(file.id()).matches("[0-9a-f]{32}");
            assertThat(body.path("size").asInt()).isEqualTo(whole.length);
            assertThat(body.path("offset").asInt()).isEqualTo(joined.size());
            joined.writeBytes(Base64.getDecoder().decode(body.path("dataBase64").asString()));
            return new ServiceReply.Ok(JSON.createObjectNode().put("received", joined.size()));
        });

        assertThat(files.put(TARGET, file)).isEqualTo(new Done<>(null));

        assertThat(joined.toByteArray()).isEqualTo(whole);
        assertThat(file.toString()).doesNotContain("모임 안내");
    }


    @Test
    @DisplayName("받은 만큼이 다르거나 답이 없으면 사본을 보냈다고 하지 않고, 올리기가 없는 브라우저면 지원하지 않는다고 답한다")
    void refusesIncompletePut() {
        UploadFile file = UploadFile.of("a.pdf", "application/pdf", new byte[] {1, 2});
        when(call(ServiceOperation.FILE_PUT)).thenReturn(new ServiceReply.Ok(JSON.createObjectNode().put("received", 1)), ServiceReply.UNREACHABLE);
        assertThatThrownBy(() -> files.put(TARGET, file)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> files.put(TARGET, file)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> files.put(TARGET.of(null), file)).isInstanceOf(IllegalStateException.class);

        when(call(ServiceOperation.FILE_PUT)).thenReturn(new ServiceReply.Failed("unknown_operation", JSON.createObjectNode()));
        assertThat(files.put(TARGET, file)).isEqualTo(new Unsupported<>());
    }


    private static <T> T done(Reply<T> reply) {
        assertThat(reply).isInstanceOf(Done.class);
        return ((Done<T>)reply).value();
    }


    private static ServiceReply part(long size, byte[] bytes) {
        return new ServiceReply.Ok(JSON.createObjectNode().put("size", size).put("dataBase64", Base64.getEncoder().encodeToString(bytes)));
    }


    private void answer(ServiceOperation operation, String result) {
        when(call(operation)).thenReturn(new ServiceReply.Ok(JSON.readTree(result)));
    }


    private ServiceReply call(ServiceOperation operation) {
        return client.call(eq(operation), eq(TARGET.browser()), any(), anyBoolean(), any(), any());
    }
}
