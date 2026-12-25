package com.bifos.assistant.mcp.tool.file.application;

import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultEntry;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultItem;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultPage;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultQuery;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceSearchQuery;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 에이전트가 요청자의 「내 파일」 을 찾아 링크를 받는 MCP 도구다(스펙 workspace REQ19, REQ20, 설계의 「{@code file_space_search} 도구(PR3a)」).
 *
 * <p>찾기는 「내 파일」 화면의 목록과 같은 {@link ArtifactVaultFinder} 로 한다. 파일 본문은 주지 않고 {@link McpFileSpaceRead} 가 읽는다(스펙 DECISION11). 요청자가 주인인 비공개
 * 에이전트에서만 찾는다. 찾은 제목이 그 에이전트의 작업 폴더로 옮겨질 수 있어서다(스펙 DECISION22). 제목과 설명이 웹에서 읽은 글일 수 있어
 * 결과를 바깥 글로 감싼다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class McpFileSpaceSearch {
    private final RunRetryBudget retries = new RunRetryBudget();

    public static final String NAME = "file_space_search";
    /** 한 번에 주는 파일 수다. 더 있으면 {@code more} 가 참이다. 넘기는 cursor 는 두지 않는다(설계 DECISION19). */
    static final int LIMIT = 20;
    static final String LINK_PREFIX = "/files?item=";
    static final String NOT_ALLOWED = "여러 사람이 함께 쓰는 에이전트라서 사용자의 파일 공간을 찾을 수 없다. 사용자 혼자 쓰는 에이전트에서만 찾을 수 있다. "
        + "찾았다고 말하지 않는다.";
    static final String UNAVAILABLE = "파일 공간을 지금 찾지 못했다. 찾았다고 말하지 않는다.";
    static final String EMPTY = "찾은 파일이 없다. 사용자에게 없다고 답하고 파일이나 링크를 지어내지 않는다.";
    static final String FOUND = "찾은 파일이다. 사용자에게 알릴 파일은 link 를 마크다운 링크로 붙인다. 파일 내용은 주지 않는다. 내용은 file_space_read 에 link 를 넘겨 읽는다.";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ArtifactVaultFinder finder;
    private final AgentService agents;
    private final ServiceTimeProperties serviceTime;


    public Map<String, Object> search(McpCaller caller, FileSpaceSearchQuery criteria) {
        Long userId = caller.user().id();
        if (!allowed(agents, caller)) {
            log.info("file space search refused userId={} executionId={}", userId, caller.executionId());
            return McpToolService.jsonFailure(
                Map.of("status", "NOT_ALLOWED", "message", NOT_ALLOWED),
                ToolFailureText.alternative(NOT_ALLOWED, "사용자에게 혼자 쓰는 에이전트에서 찾거나 「내 파일」 화면(/files)에서 찾으라고 안내한다"));
        }
        try {
            ZoneId zone = serviceTime.zone();
            Instant since = criteria.from() == null ? null : criteria.from().atStartOfDay(zone).toInstant();
            Instant until = criteria.to() == null ? null : criteria.to().plusDays(1).atStartOfDay(zone).toInstant();
            ArtifactVaultPage page = finder.page(
                userId, new ArtifactVaultQuery(criteria.kind(), criteria.query(), null, null, LIMIT, since, until));
            List<Map<String, Object>> files = new ArrayList<>();
            for (ArtifactVaultEntry entry : page.items()) {
                files.add(file(entry, zone));
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("files", files);
            body.put("more", page.nextCursor() != null);
            body.put("message", files.isEmpty() ? EMPTY : FOUND);
            return McpToolService.success(ExternalData.wrap(JSON.writeValueAsString(body)));
        } catch (RuntimeException ex) {
            log.warn(
                "file space search failed userId={} executionId={} exceptionClass={}", userId, caller.executionId(),
                ex.getClass().getSimpleName());
            if (McpToolService.temporaryFailure(ex)) {
                return McpToolService.retryServerFailure(retries, caller, NAME, "UNAVAILABLE");
            }
            return McpToolService.jsonFailure(
                Map.of("status", "UNAVAILABLE", "message", UNAVAILABLE),
                ToolFailureText.alternative(UNAVAILABLE, "잠시 뒤 다시 찾아 달라고 사용자에게 알린다"));
        }
    }


    /**
     * origin 실행의 에이전트가 요청자가 주인인 비공개 에이전트인가. 사진 첨부와 같은 규칙이라 그 판정을 그대로 쓴다(ADR-091). 호출마다 읽어
     * 실행 도중 그룹에 공개하면 그 뒤의 호출부터 거절한다. 읽기 도구도 같은 판정을 쓴다(file-space-read 스펙 REQ4).
     */
    static boolean allowed(AgentService agents, McpCaller caller) {
        Long userId = caller.user().id();
        return Optional.ofNullable(caller.originExecution().agentId())
            .flatMap(agents::findById)
            .filter(agent -> !agent.isDeleted() && agent.acceptsAttachmentsFrom(userId))
            .isPresent();
    }


    private static Map<String, Object> file(ArtifactVaultEntry entry, ZoneId zone) {
        ArtifactVaultItem item = entry.item();
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("title", displayTitle(item.path(), item.title()));
        file.put("description", item.description());
        file.put("kind", item.kind() == null ? "other" : item.kind().toLowerCase(Locale.ROOT));
        file.put("savedOn", LocalDate.ofInstant(item.vaultedAt(), zone).toString());
        file.put("conversation", entry.conversationTitle());
        file.put("link", LINK_PREFIX + item.id());
        return file;
    }


    /**
     * 목록이 보이는 이름이다. 화면의 {@code displayName}({@code web/src/lib/my-files.ts})과 같은 규칙이다. 제목이 있으면 제목, {@code index.html}
     * 이면 폴더 이름, 만든 그림({@code generated/})은 확장자를 뗀 이름, 그 밖은 파일 이름이다.
     */
    static String displayTitle(String path, String title) {
        if (title != null && !title.isBlank()) {
            return title.trim();
        }
        String[] parts = Arrays.stream(path.split("/")).filter(part -> !part.isEmpty()).toArray(String[]::new);
        String name = parts.length == 0 ? path : parts[parts.length - 1];
        if (name.equalsIgnoreCase("index.html") && parts.length > 1) {
            return parts[parts.length - 2];
        }
        int dot = name.lastIndexOf('.');
        if (path.startsWith("generated/") && dot > 0) {
            return name.substring(0, dot);
        }
        return name;
    }


    public static McpToolDeclaration declaration() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("query", Map.of("type", "string", "minLength", 1, "maxLength", 100));
        properties.put("kind", Map.of("type", "string", "enum", List.of("image", "document", "table")));
        properties.put("from", Map.of("type", "string"));
        properties.put("to", Map.of("type", "string"));
        return new McpToolDeclaration(
            NAME, "Search the user file space (my files) by words, kind, or date.",
            "사용자의 파일 공간(내 파일)에서 파일을 찾는다. 사용자가 파일 공간에서 무엇을 찾아 달라고 하면 부른다. query 는 제목, 설명, 파일 이름, "
                + "나온 대화 제목에 든 낱말이고 kind 는 image(그림), document(문서), table(표)이다. from, to(YYYY-MM-DD)는 넣은 날의 범위이고 양 끝을 포함한다. "
                + "넣은 차례의 최신순으로 20개까지 title, description, kind, savedOn, conversation(나온 대화 제목), link 를 주고 더 있으면 more 가 참이다. "
                + "more 면 낱말이나 기간으로 좁혀 다시 부른다. 파일 내용은 주지 않는다. 내용은 file_space_read 에 link 를 넘겨 읽는다. 찾은 파일은 link 를 마크다운 링크로 답에 붙인다. "
                + "결과가 비면 없다고 답하고 지어내지 않는다. 사용자 혼자 쓰는 에이전트에서만 쓸 수 있다. isError 면 찾지 못한 것이다. 찾았다고 말하지 않는다.",
            Map.of("type", "object", "additionalProperties", false, "properties", properties),
            McpToolRule.RETRYABLE);
    }
}
