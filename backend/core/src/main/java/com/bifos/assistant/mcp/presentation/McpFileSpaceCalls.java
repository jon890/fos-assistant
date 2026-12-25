package com.bifos.assistant.mcp.presentation;

import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;
import static com.bifos.assistant.mcp.presentation.McpRpc.text;

import com.bifos.assistant.chat.artifact.application.dto.VaultListKind;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpacePut;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceSearchQuery;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceRead;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceSearch;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.regex.Pattern;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * {@code file_space_put}, {@code file_space_search}, {@code file_space_read} 의 인자 검사와 호출이다. {@link McpController} 가 이름으로 이곳에 보낸다.
 *
 * <p>넣기의 인자는 {@code path}, {@code title}, {@code description} 셋만 받는다. 대화와 사용자는 인자로 받지 않는다(ADR-032).
 * 모델은 쓰지 않는 선택 인자에 {@code null} 을 자주 보내므로 선택 인자의 {@code null} 은 없는 것으로 본다.
 */
@Component
@RequiredArgsConstructor
public class McpFileSpaceCalls {
    private static final Set<String> FIELDS = Set.of("path", "title", "description");
    /** 넣기와 찾기 도구의 이름이다. {@link McpController} 가 import 없이 쓴다. */
    static final String PUT = McpFileSpacePut.PUT;
    static final String SEARCH = McpFileSpaceSearch.NAME;
    static final String READ = McpFileSpaceRead.NAME;
    private static final Set<String> READ_FIELDS = Set.of("link", "offset");
    private static final Pattern ITEM = Pattern.compile("item=(\\d{1,18})");
    private static final Set<String> SEARCH_FIELDS = Set.of("query", "kind", "from", "to");
    private static final int QUERY_MAX = 100;

    private final McpFileSpacePut fileSpace;
    private final McpFileSpaceSearch fileSpaceSearch;
    private final McpFileSpaceRead fileSpaceRead;


    /**
     * 읽기의 인자는 {@code link}(필수 글)와 {@code offset}(선택 0 이상 정수)이다. 칸 자체가 틀리면 인자 오류이고, 링크가 「내 파일」 링크 꼴이 아니면
     * {@code INVALID_LINK} 결과다(docs/features/agent/file-space-read/design.md 의 「{@code file_space_read} 도구」).
     */
    Map<String, Object> read(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode offset = arguments.get("offset");
        if (!READ_FIELDS.containsAll(arguments.propertyNames())
            || !text(arguments, "link")
            || offset != null && !offset.isNull() && (!offset.canConvertToInt() || !offset.isIntegralNumber() || offset.asInt() < 0)) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        OptionalLong item = itemOf(arguments.get("link").asString());
        if (item.isEmpty()) {
            return response(id, McpFileSpaceRead.invalidLink());
        }
        return response(id, fileSpaceRead.read(caller, item.getAsLong(), offset == null || offset.isNull() ? 0 : offset.asInt()));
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


    /** 찾기의 인자는 모두 선택이다. 모르는 칸, 글이 아닌 값, 받지 않는 종류, 날짜 형식이 아닌 날, {@code to} 보다 뒤인 {@code from} 은 인자 오류다. */
    Map<String, Object> search(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (!SEARCH_FIELDS.containsAll(arguments.propertyNames())
            || !optionalText(arguments, "query")
            || !optionalText(arguments, "kind")
            || !optionalText(arguments, "from")
            || !optionalText(arguments, "to")) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        String query = Optional.ofNullable(optional(arguments, "query")).map(String::strip).filter(text -> !text.isEmpty())
            .orElse(null);
        String kindText = optional(arguments, "kind");
        Optional<VaultListKind> kind = kindOf(kindText);
        Optional<LocalDate> from = dayOf(optional(arguments, "from"));
        Optional<LocalDate> to = dayOf(optional(arguments, "to"));
        if ((query != null && query.length() > QUERY_MAX)
            || (kindText != null && kind.isEmpty())
            || (optional(arguments, "from") != null && from.isEmpty())
            || (optional(arguments, "to") != null && to.isEmpty())
            || (from.isPresent() && to.isPresent() && from.get().isAfter(to.get()))) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(
            id,
            fileSpaceSearch.search(
                caller, new FileSpaceSearchQuery(query, kind.orElse(null), from.orElse(null), to.orElse(null))));
    }


    /** 도구가 받는 종류는 그림, 문서, 표 셋이다. 파일 탭의 {@code FILE} 은 받지 않는다. */
    private static Optional<VaultListKind> kindOf(String text) {
        if (text == null) {
            return Optional.empty();
        }
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "image" -> Optional.of(VaultListKind.IMAGE);
            case "document" -> Optional.of(VaultListKind.DOCUMENT);
            case "table" -> Optional.of(VaultListKind.TABLE);
            default -> Optional.empty();
        };
    }


    private static Optional<LocalDate> dayOf(String text) {
        if (text == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.parse(text));
        } catch (DateTimeParseException ex) {
            return Optional.empty();
        }
    }


    Map<String, Object> put(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (!FIELDS.containsAll(arguments.propertyNames())
            || !text(arguments, "path")
            || arguments.get("path").asString().isBlank()
            || !optionalText(arguments, "title")
            || !optionalText(arguments, "description")) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(
            id,
            fileSpace.put(
                caller, arguments.get("path").asString(), optional(arguments, "title"), optional(arguments, "description")));
    }


    private static boolean optionalText(JsonNode arguments, String name) {
        JsonNode value = arguments.get(name);
        return value == null || value.isNull() || value.isTextual();
    }


    private static String optional(JsonNode arguments, String name) {
        JsonNode value = arguments.get(name);
        return value == null || value.isNull() ? null : value.asString();
    }
}
