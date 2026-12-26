package com.bifos.assistant.mcp.tool.file.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.OptionalLong;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceFailure;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpacePage;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceReadArguments;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.artifact.application.VaultFileTexts;
import com.bifos.assistant.chat.artifact.application.dto.VaultFileText;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.ToolResultSize;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 에이전트가 「내 파일」 링크로 파일 하나의 글을 읽는 MCP 도구다(docs/features/agent/file-space-read/design.md 의 「{@code file_space_read} 도구」).
 *
 * <p>찾기와 같이 요청자가 주인이고 혼자 쓰는 에이전트에서만 읽는다(스펙 REQ4). 본문은 한 번에 40,000자까지이고, Hermes 가 재는 결과 전체가
 * 48,000자를 넘지 않게 더 짧게 자른다. 남은 글은 {@code next_offset} 으로 이어 읽는다(스펙 REQ3). 성공과 실패 결과를 모두 바깥 글로 감싼다(스펙 REQ5).
 *
 * <p>결과 글은 메타 JSON 한 줄, {@code ---} 줄, 감싸지 않은 본문이다. 본문을 JSON 칸에 넣으면 Hermes 가 한 번 더 감싸 따옴표가 두 번
 * 이스케이프된다(설계 DECISION3).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpFileSpaceRead implements McpTool<FileSpaceReadArguments> {
    private final RunRetryBudget retries = new RunRetryBudget();

    /** 한 번에 주는 본문의 최대 글자 수(코드 포인트)다(스펙 DECISION2). */
    static final int BODY_MAX = 40_000;
    /** 자르는 자리의 앞 이만큼 안에 줄바꿈이 있으면 그 줄 끝에서 자른다. CSV 한 줄이 두 결과로 갈리지 않게 한다. */
    static final int LINE_LOOKBACK = 2_000;
    private static final Pattern ITEM = Pattern.compile("item=(\\d{1,18})");
    static final String SEPARATOR = "\n---\n";
    static final String NOT_ALLOWED = "여러 사람이 함께 쓰는 에이전트라서 사용자의 파일을 읽을 수 없다. 사용자 혼자 쓰는 에이전트에서만 읽을 수 있다. "
        + "읽었다고 말하지 않는다.";
    static final String NOT_FOUND = "그 링크의 파일을 찾지 못했다. 지웠거나 없는 파일이다. 읽었다고 말하지 않는다.";
    static final String INVALID_LINK = "「내 파일」 링크가 아니다. 링크는 /files?item=<번호> 꼴이다. 읽었다고 말하지 않는다.";
    static final String UNSUPPORTED_FORMAT = "글로 읽지 못하는 형식이다. 엑셀, PDF, 워드, 파워포인트, 그림은 제목과 설명만 안다. 읽었다고 말하지 않는다.";
    static final String UNREADABLE_TEXT = "글 파일이지만 글자를 풀지 못했다. 읽었다고 말하지 않는다.";
    static final String UNAVAILABLE = "파일을 지금 읽지 못했다. 읽었다고 말하지 않는다.";
    static final String COMPLETE = "끝까지 읽었다.";
    static final String TRUNCATED = "글이 잘렸다. 이어 읽으려면 next_offset 을 offset 으로 넣어 다시 부른다. 질문에 앞부분만 필요하면 더 읽지 않는다.";
    static final String PAST_END = "이미 끝까지 읽었다. 더 읽을 글이 없다.";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final VaultFileTexts texts;
    private final AgentService agents;


    @Override
    public McpToolName name() {
        return McpToolName.FILE_SPACE_READ;
    }


    @Override
    public int order() {
        return 260;
    }


    @Override
    public String lead() {
        return "Read the text of one file in the user file space (my files) by its link.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<FileSpaceReadArguments> arguments() {
        return FileSpaceReadArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, FileSpaceReadArguments arguments) {
        OptionalLong item = itemOf(arguments.link());
        if (item.isEmpty()) {
            return failure(FileSpaceFailure.Status.INVALID_LINK, INVALID_LINK, "file_space_search 로 찾아 받은 link 를 그대로 넘긴다");
        }
        long itemId = item.getAsLong();
        int offset = arguments.offset() == null ? 0 : arguments.offset();
        if (!McpFileSpaceSearch.allowed(agents, caller)) {
            log.info("file space read refused userId={} executionId={}", caller.user().id(), caller.executionId());
            return failure(FileSpaceFailure.Status.NOT_ALLOWED, NOT_ALLOWED, "사용자에게 혼자 쓰는 에이전트에서 묻거나 「내 파일」 화면(/files)에서 열어 보라고 안내한다");
        }
        VaultFileText file;
        try {
            file = texts.text(caller.user().id(), itemId, offset, BODY_MAX);
        } catch (RuntimeException ex) {
            // 제목과 설명, 본문은 로그에 남기지 않는다. 제목은 암호화한 메타에 있다
            log.warn(
                "file space read failed executionId={} itemId={} exceptionClass={}", caller.executionId(), itemId,
                ex.getClass().getSimpleName());
            if (RetryFailure.temporary(ex)) {
                return RetryFailure.server(retries, caller, McpToolName.FILE_SPACE_READ, RetryFailure.Status.FILE_UNAVAILABLE);
            }
            return unavailable();
        }
        return switch (file.status()) {
            case READ -> new McpToolResult(page(file, itemId, offset), false);
            case NOT_FOUND -> failure(FileSpaceFailure.Status.NOT_FOUND, NOT_FOUND, "file_space_search 로 다시 찾아 받은 link 로 읽는다");
            case UNSUPPORTED_FORMAT -> unsupported(file, itemId);
            case UNREADABLE_TEXT -> failure(FileSpaceFailure.Status.UNREADABLE_TEXT, UNREADABLE_TEXT, "사용자에게 파일을 UTF-8 로 다시 저장해 넣어 달라고 안내한다");
            case BUSY -> RetryFailure.unavailable(retries, caller, RetryFailure.Status.FILE_UNAVAILABLE, "busy", "파일을 사용 중이라 읽지 못했다.",
                "잠시 기다린 뒤 같은 위치부터 한 번만 다시 읽는다");
        };
    }


    /** {@code /files?item=<번호>} 와 그 앞에 서비스 주소가 붙은 꼴에서 번호를 꺼낸다. 경로가 {@code /files} 가 아니면 빈 값이다. */
    static OptionalLong itemOf(String link) {
        try {
            URI uri = new URI(link.strip());
            if (!"/files".equals(uri.getPath()) || uri.getRawQuery() == null) {
                return OptionalLong.empty();
            }
            for (String part : uri.getRawQuery().split("&")) {
                var matched = ITEM.matcher(part);
                if (matched.matches()) {
                    return OptionalLong.of(Long.parseLong(matched.group(1)));
                }
            }
            return OptionalLong.empty();
        } catch (URISyntaxException ex) {
            return OptionalLong.empty();
        }
    }


    /**
     * 성공 결과의 글이다. 본문 40,000자와 Hermes 셈 48,000자 가운데 먼저 닿는 쪽까지 담고 바깥 글로 감싼다.
     *
     * @param file {@code offset} 부터 {@link #BODY_MAX} 글자까지의 구간과 전체 글자 수를 담은 읽기 결과
     */
    static String page(VaultFileText file, long itemId, int offset) {
        int total = file.total();
        if (offset >= total) {
            return ExternalData.wrap(meta(file, itemId, offset, 0, total, null, PAST_END) + SEPARATOR);
        }
        int remaining = total - offset;
        String rest = file.text();
        // 메타 줄은 가장 긴 숫자와 긴 문장으로 먼저 재 둔다. 실제 메타는 이보다 길지 않다
        String metaBound = meta(file, itemId, offset, total, total, total, TRUNCATED);
        int returned = lineEnd(rest, largestFitting(metaBound, rest, Math.min(BODY_MAX, remaining)), remaining);
        Integer next = offset + returned < total ? offset + returned : null;
        String body = rest.substring(0, rest.offsetByCodePoints(0, returned));
        String meta = meta(file, itemId, offset, returned, total, next, next == null ? COMPLETE : TRUNCATED);
        return ExternalData.wrap(meta + SEPARATOR + body);
    }


    /** 메타 줄과 함께 감쌌을 때 Hermes 셈이 상한 안인 가장 긴 본문 글자 수다. 길이는 글자 수에 따라 줄지 않아 반씩 좁혀 찾는다. */
    static int largestFitting(String meta, String rest, int max) {
        int low = 0;
        int high = max;
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (resultLength(meta, rest, middle) <= ToolResultSize.MAX) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }


    static int resultLength(String meta, String rest, int count) {
        return ToolResultSize.hermesLength(ExternalData.wrap(meta + SEPARATOR + rest.substring(0, rest.offsetByCodePoints(0, count))));
    }


    /** 남은 글을 다 담지 못하면 자르는 자리의 앞 {@link #LINE_LOOKBACK} 글자 안의 마지막 줄바꿈 뒤로 당긴다. 없으면 그 글자에서 자른다. */
    static int lineEnd(String rest, int count, int remaining) {
        if (count >= remaining || count == 0) {
            return count;
        }
        int end = rest.offsetByCodePoints(0, count);
        int floor = rest.offsetByCodePoints(0, Math.max(0, count - LINE_LOOKBACK));
        int newline = rest.lastIndexOf('\n', end - 1);
        return newline >= floor ? rest.codePointCount(0, newline + 1) : count;
    }


    private static String meta(VaultFileText file, long itemId, int offset, int returned, int total, @Nullable Integer next, String message) {
        return JSON.writeValueAsString(new FileSpacePage(McpFileSpaceSearch.displayTitle(file.path(), file.title()), file.description(),
            McpFileSpaceSearch.LINK_PREFIX + itemId, file.format(), offset, returned, total, next, message));
    }


    /** 제목과 설명도 웹에서 온 글일 수 있어 감싼다. */
    private static McpToolResult unsupported(VaultFileText file, long itemId) {
        return McpToolResult.externalFailed(
            new FileSpaceFailure.Unsupported(FileSpaceFailure.Status.UNSUPPORTED_FORMAT, McpFileSpaceSearch.displayTitle(file.path(), file.title()),
                file.description(), file.format(), McpFileSpaceSearch.LINK_PREFIX + itemId, UNSUPPORTED_FORMAT),
            ToolFailureText.alternative(UNSUPPORTED_FORMAT, "제목과 설명으로 답하고, 내용은 사용자에게 「내 파일」 화면에서 열어 보라고 안내한다"));
    }


    private static McpToolResult unavailable() {
        return failure(FileSpaceFailure.Status.UNAVAILABLE, UNAVAILABLE, "잠시 뒤 다시 읽어 달라고 사용자에게 알린다");
    }


    private static McpToolResult failure(FileSpaceFailure.Status status, String message, String next) {
        return McpToolResult.externalFailed(new FileSpaceFailure(status, message), ToolFailureText.alternative(message, next));
    }
}
