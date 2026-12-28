package com.bifos.assistant.browser.service.application;

import com.bifos.assistant.browser.domain.BrowserFileLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 서명한 브라우저 서비스의 파일 응답을 검사하고 조각을 한 파일로 모은다. 요청과 응답 하나의 상한이 파일보다 작아 나눠 주고받는다. */
@Component
@RequiredArgsConstructor
public class BrowserServiceFiles implements BrowserFileLink {

    /** 서비스가 받는 중인 파일을 기다리는 시간보다 길어야 한다. */
    private static final Duration LATEST_DEADLINE = Duration.ofSeconds(12);
    /** 서비스가 모르는 동작에 서명해 주는 원인 code 다. 이미지의 {@code protocol.ts} 가 원본이다. */
    private static final String UNKNOWN_OPERATION = "unknown_operation";
    /** 한 번에 보내는 원본 바이트 수다. base64 로 바꿔도 요청 본문의 상한 1MiB 안에 든다. */
    private static final int PART_BYTES = 512 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BrowserServiceClient client;


    @Override
    public Reply<Latest> latest(Target target) {
        return latest(target, Map.of());
    }


    @Override
    public Reply<Latest> named(Target target, String name) {
        return latest(target, Map.of("name", name));
    }


    private Reply<Latest> latest(Target target, Map<String, Object> body) {
        Optional<JsonNode> answered = call(target, ServiceOperation.FILE_LATEST, LATEST_DEADLINE, body);
        if (answered.isEmpty()) {
            return new Unsupported<>();
        }
        JsonNode result = answered.get();
        JsonNode file = result.path("file");
        JsonNode remaining = result.path("remaining");
        JsonNode others = result.path("others");
        // 대화를 가리지 않는 앞 이미지의 답을 이 대화의 파일로 쓰지 않는다
        require(String.valueOf(target.conversationId()).equals(result.path("conversation").asString("")));
        require(result.path("downloading").isBoolean() && count(remaining) && count(others));
        if (file.isNull()) {
            return new Done<>(new Latest(Optional.empty(), result.path("downloading").asBoolean(), remaining.asInt(), others.asInt()));
        }
        String id = file.path("id").asString("");
        String name = file.path("name").asString("");
        require(!id.isEmpty() && !name.isBlank() && file.path("size").isIntegralNumber() && file.path("size").asLong() > 0
            && file.path("secondsAgo").isIntegralNumber() && file.path("secondsAgo").asLong() >= 0 && file.path("earlier").isBoolean());
        ReceivedFile received = new ReceivedFile(
            id, name, file.path("size").asLong(), file.path("secondsAgo").asLong(), file.path("earlier").asBoolean());
        return new Done<>(new Latest(Optional.of(received), result.path("downloading").asBoolean(), remaining.asInt(), others.asInt()));
    }


    private static boolean count(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.asInt() >= 0;
    }


    @Override
    public Reply<byte[]> read(Target target, ReceivedFile file) {
        byte[] whole = new byte[Math.toIntExact(file.size())];
        int offset = 0;
        while (offset < whole.length) {
            Optional<JsonNode> answered = call(target, ServiceOperation.FILE_READ, BrowserServiceScreens.DEADLINE, Map.of("id", file.id(), "offset", offset));
            if (answered.isEmpty()) {
                return new Unsupported<>();
            }
            JsonNode part = answered.get();
            byte[] bytes = Base64.getDecoder().decode(part.path("dataBase64").asString(""));
            // 읽는 사이 파일이 바뀌었으면 섞인 파일을 만들지 않는다
            require(part.path("size").asLong(-1) == file.size() && bytes.length > 0 && bytes.length <= whole.length - offset);
            System.arraycopy(bytes, 0, whole, offset, bytes.length);
            offset += bytes.length;
        }
        return new Done<>(whole);
    }


    @Override
    public Reply<Void> remove(Target target, ReceivedFile file) {
        return call(target, ServiceOperation.FILE_REMOVE, BrowserServiceScreens.DEADLINE, Map.of("id", file.id())).isPresent() ? new Done<>(null)
            : new Unsupported<>();
    }


    @Override
    public Reply<Void> put(Target target, UploadFile file) {
        byte[] whole = file.body();
        for (int offset = 0; offset < whole.length; offset += PART_BYTES) {
            byte[] part = Arrays.copyOfRange(whole, offset, Math.min(offset + PART_BYTES, whole.length));
            Optional<JsonNode> answered = call(target, ServiceOperation.FILE_PUT, BrowserServiceScreens.DEADLINE, Map.of("id", file.id(), "name", file.name(),
                "type", file.type(), "size", whole.length, "offset", offset, "dataBase64", Base64.getEncoder().encodeToString(part)));
            if (answered.isEmpty()) {
                return new Unsupported<>();
            }
            require(answered.get().path("received").asInt(-1) == offset + part.length);
        }
        return new Done<>(null);
    }


    /** 동작이 없는 옛 이미지면 비어 있다. */
    private Optional<JsonNode> call(Target target, ServiceOperation operation, Duration deadline, Map<String, Object> body) {
        require(target.conversationId() != null);
        Map<String, Object> asked = new LinkedHashMap<>(body);
        asked.put(BrowserServiceScreens.CONVERSATION, String.valueOf(target.conversationId()));
        ServiceReply reply = client.call(operation, target.browser(), deadline, true, BrowserScreenLink.TOOL, JSON.writeValueAsBytes(asked));
        if (reply instanceof ServiceReply.Ok ok && ok.result().isObject()) {
            return Optional.of(ok.result());
        }
        if (reply instanceof ServiceReply.Failed failed && UNKNOWN_OPERATION.equals(failed.code())) {
            return Optional.empty();
        }
        throw new IllegalStateException("browser file request failed");
    }


    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalStateException("invalid browser file reply");
        }
    }
}
