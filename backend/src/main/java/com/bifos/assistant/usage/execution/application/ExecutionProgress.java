package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.ExecutionLastToolRow;
import com.bifos.assistant.usage.execution.infra.ExecutionProgressRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionProgressRow;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 맡긴 실행의 마지막 중간 안내 한 줄을 실행 줄에 적고 읽는다. 맡긴 일 카드의 한 줄이 이것을 쓴다(spec mobile-default-chat REQ8,
 * DECISION4).
 *
 * <p>안내는 모델이 쓴 글이라 답 본문처럼 암호화한다(ADR-20261008 / data-encryption). AAD 는
 * {@code agent_execution:<실행 번호>:progress:user:<실행 주인>} 이다. 풀지 못한 안내는 없는 것으로 보고 카드가 도구 이름의 문구를 쓴다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ExecutionProgress {

    /** 저장하는 안내 한 줄의 최대 글자 수(코드 포인트)다. 넘으면 잘라 끝에 말줄임표를 붙인다. */
    public static final int LINE_LIMIT = 200;

    /**
     * 저장하는 안내 한 줄의 최대 UTF-8 바이트 수다. 암호문({@code v1.} + IV + base64url)이 칸 길이 1024 안에 들도록 4바이트 글자가 많은
     * 안내는 200자보다 먼저 자른다.
     */
    static final int BYTE_LIMIT = 700;

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final String ELLIPSIS = "…";

    private final ExecutionProgressRepository progress;
    private final TextCipher cipher;


    /**
     * 도는 실행의 마지막 중간 안내를 한 줄로 적는다. 줄바꿈과 겹친 공백은 공백 하나로 줄인다. 빈 안내와 주인이 없는 실행은 적지 않는다.
     *
     * @return 적었으면 참. 실행이 이미 끝났으면 거짓이다
     */
    @Transactional
    public boolean record(AgentExecution execution, String text) {
        String line = oneLine(text);
        if (line == null || execution.id() == null || execution.userId() == null) {
            return false;
        }
        if (!cipher.enabled()) {
            return progress.record(execution.id(), line, null) > 0;
        }
        SealedText sealed = cipher.seal(execution.userId(), aad(execution.id(), execution.userId()), line)
            .orElseThrow(() -> new IllegalStateException("progress encryption is not enabled"));
        return progress.record(execution.id(), sealed.content(), sealed.keyId()) > 0;
    }


    /** 실행마다 적힌 안내다. 안내가 없거나 풀지 못한 실행은 빠진다. */
    @Transactional(readOnly = true)
    public Map<Long, String> lines(Collection<AgentExecution> executions) {
        Map<Long, AgentExecution> byId = executions.stream()
            .filter(execution -> execution.id() != null)
            .collect(Collectors.toMap(AgentExecution::id, Function.identity(), (left, right) -> left));
        if (byId.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> lines = new HashMap<>();
        for (ExecutionProgressRow row : progress.findLines(List.copyOf(byId.keySet()))) {
            open(byId.get(row.getExecutionId()), row).ifPresent(line -> lines.put(row.getExecutionId(), line));
        }
        return lines;
    }


    /** 실행마다 마지막으로 시작한 도구의 이름이다. 도구를 부르지 않은 실행은 빠진다. */
    @Transactional(readOnly = true)
    public Map<Long, String> lastTools(Collection<Long> executionIds) {
        List<Long> ids = executionIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return progress.findLastTools(ids).stream()
            .filter(row -> row.getToolName() != null)
            .collect(Collectors.toMap(ExecutionLastToolRow::getExecutionId, ExecutionLastToolRow::getToolName,
                (left, right) -> left));
    }


    /** 안내를 카드의 한 줄로 줄인다. 비면 null 이다. */
    static String oneLine(String text) {
        if (text == null) {
            return null;
        }
        String line = WHITESPACE.matcher(text).replaceAll(" ").strip();
        if (line.isEmpty()) {
            return null;
        }
        if (line.codePointCount(0, line.length()) <= LINE_LIMIT && bytes(line) <= BYTE_LIMIT) {
            return line;
        }
        int end = line.offsetByCodePoints(0, Math.min(LINE_LIMIT - 1, line.codePointCount(0, line.length())));
        String cut = line.substring(0, end);
        while (bytes(cut) + bytes(ELLIPSIS) > BYTE_LIMIT) {
            cut = cut.substring(0, cut.offsetByCodePoints(cut.length(), -1));
        }
        return cut.stripTrailing() + ELLIPSIS;
    }


    private static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }


    private Optional<String> open(AgentExecution execution, ExecutionProgressRow row) {
        if (row.getKeyId() == null) {
            return Optional.ofNullable(row.getLine());
        }
        if (execution == null || execution.userId() == null) {
            return Optional.empty();
        }
        Optional<String> opened = cipher.open(row.getKeyId(), execution.userId(), aad(execution.id(), execution.userId()), row.getLine());
        if (opened.isEmpty()) {
            log.warn("중간 안내를 풀지 못했다 executionId={}", execution.id());
        }
        return opened;
    }


    private static String aad(Long executionId, Long ownerUserId) {
        return "agent_execution:" + executionId + ":progress:user:" + ownerUserId;
    }
}
