package com.bifos.assistant.acp.infra;

import com.bifos.assistant.runtime.domain.TokenUsage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * ZeroClaw 가 모델을 부를 때마다 한 줄씩 덧붙이는 비용 기록 파일({@code costs.jsonl})을 읽는다.
 *
 * <p>ZeroClaw 는 ACP 응답에 모델도 토큰 수도 넣지 않고 이 파일에만 남긴다(스펙 DECISION23). 한 줄은
 * {@code {"usage":{"model","input_tokens","output_tokens","cached_input_tokens","total_tokens",…},"conversation_id",…}}
 * 이고 {@code conversation_id} 가 ACP 세션 번호다(ZeroClaw 0.9.0 의 {@code CostRecord}). 파일 모양이 바뀌면 조용히 0 을
 * 적지 않고 읽지 못한 것으로 답한다. ACP 밖의 런타임 전용 코드라 이 클래스 밖으로 파일 모양이 나가지 않게 한다.
 */
@Slf4j
final class ZeroclawCostLedger implements AcpUsageLedger {

    /** 한 실행 뒤에 읽는 기록의 상한이다. 넘으면 앞쪽을 버리고 끝쪽만 읽는다. */
    private static final int READ_LIMIT = 4 * 1024 * 1024;

    private final String fileTemplate;
    private final JsonMapper mapper;


    /** @param fileTemplate Control Plane 이 보는 기록 파일 자리. {@code {unit}} 은 격리 단위로 바뀐다. 비어 있으면 늘 읽지 못한다 */
    ZeroclawCostLedger(String fileTemplate, JsonMapper mapper) {
        this.fileTemplate = fileTemplate;
        this.mapper = mapper;
    }


    @Override
    public long mark(String unit) {
        Path file = fileOf(unit);
        if (file == null) {
            return 0;
        }
        try {
            return Files.size(file);
        } catch (IOException ex) {
            // 아직 한 번도 모델을 부르지 않은 디렉터리에는 파일이 없다. 끝난 뒤 다시 보고 없으면 그때 알린다
            return 0;
        }
    }


    @Override
    public AcpUsageReading read(String unit, long mark, String sessionId) {
        Path file = fileOf(unit);
        if (file == null) {
            log.warn("ZeroClaw 의 비용 기록 파일 자리가 설정에 없어 토큰을 읽지 못했다 unit={}", unit);
            return null;
        }
        String text;
        try {
            text = tail(file, mark);
        } catch (NoSuchFileException ex) {
            log.warn("ZeroClaw 의 비용 기록 파일이 없어 토큰을 읽지 못했다 unit={}", unit);
            return null;
        } catch (IOException ex) {
            log.warn("ZeroClaw 의 비용 기록 파일을 읽지 못했다 unit={} cause={}", unit, ex.getClass().getSimpleName());
            return null;
        }
        return sum(text, sessionId, unit);
    }


    private AcpUsageReading sum(String text, String sessionId, String unit) {
        long input = 0;
        long cached = 0;
        long output = 0;
        long total = 0;
        String model = null;
        int calls = 0;
        int unreadable = 0;
        for (String line : text.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode record;
            try {
                record = mapper.readTree(line);
            } catch (JacksonException ex) {
                // 쓰는 중인 마지막 줄일 수 있다. 이 세션의 줄을 하나도 찾지 못했을 때만 모양이 달라진 것으로 본다
                unreadable++;
                continue;
            }
            if (!sessionId.equals(record.path("conversation_id").asString(null))) {
                continue;
            }
            JsonNode usage = record.path("usage");
            if (!usage.path("input_tokens").isNumber() || !usage.path("output_tokens").isNumber()) {
                log.warn("ZeroClaw 의 비용 기록 줄 모양이 달라 토큰을 읽지 못했다 unit={} session={}", unit, sessionId);
                return null;
            }
            long in = usage.get("input_tokens").asLong();
            long out = usage.get("output_tokens").asLong();
            input += in;
            output += out;
            cached += usage.path("cached_input_tokens").asLong(0);
            total += usage.path("total_tokens").isNumber() ? usage.get("total_tokens").asLong() : in + out;
            model = usage.path("model").isString() ? usage.get("model").asString() : model;
            calls++;
        }
        if (calls == 0 && unreadable > 0) {
            log.warn("ZeroClaw 의 비용 기록에 읽지 못한 줄만 있어 토큰을 읽지 못했다 unit={} lines={}", unit, unreadable);
            return null;
        }
        return new AcpUsageReading(
            calls == 0 ? TokenUsage.empty() : new TokenUsage(input, cached, output, total), model, calls);
    }


    private Path fileOf(String unit) {
        return fileTemplate == null || fileTemplate.isBlank() ? null : Path.of(fileTemplate.replace("{unit}", unit));
    }


    /** {@code mark} 뒤에 붙은 글이다. 파일이 줄었으면 다시 쓴 것으로 보고 처음부터 읽는다. */
    private static String tail(Path file, long mark) throws IOException {
        try (SeekableByteChannel channel = Files.newByteChannel(file, StandardOpenOption.READ)) {
            long size = channel.size();
            long from = Math.max(mark > size ? 0 : mark, size - READ_LIMIT);
            ByteBuffer buffer = ByteBuffer.allocate((int)(size - from));
            channel.position(from);
            int read = 0;
            while (buffer.hasRemaining() && read >= 0) {
                read = channel.read(buffer);
            }
            return new String(buffer.array(), 0, buffer.position(), StandardCharsets.UTF_8);
        }
    }
}
