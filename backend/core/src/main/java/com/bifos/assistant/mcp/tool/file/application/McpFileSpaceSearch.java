package com.bifos.assistant.mcp.tool.file.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.chat.artifact.application.dto.VaultListKind;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceFailure;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceFound;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceSearchArguments;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultEntry;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultItem;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultPage;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultQuery;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 에이전트가 요청자의 「내 파일」 을 찾아 링크를 받는 MCP 도구다(스펙 workspace REQ19, REQ20, 설계의 「{@code file_space_search} 도구(PR3a)」).
 *
 * <p>찾기는 「내 파일」 화면의 목록과 같은 {@link ArtifactVaultFinder} 로 한다. 파일 본문은 주지 않고 {@link McpFileSpaceRead} 가 읽는다(스펙 DECISION11). 요청자가 주인인 비공개
 * 에이전트에서만 찾는다. 찾은 제목이 그 에이전트의 작업 폴더로 옮겨질 수 있어서다(스펙 DECISION22). 제목과 설명이 웹에서 읽은 글일 수 있어
 * 결과를 바깥 글로 감싼다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpFileSpaceSearch implements McpTool<FileSpaceSearchArguments> {
    private final RunRetryBudget retries = new RunRetryBudget();

    /** 한 번에 주는 파일 수다. 더 있으면 {@code more} 가 참이다. 넘기는 cursor 는 두지 않는다(설계 DECISION19). */
    static final int LIMIT = 20;
    static final String LINK_PREFIX = "/files?item=";
    static final String NOT_ALLOWED = "여러 사람이 함께 쓰는 에이전트라서 사용자의 파일 공간을 찾을 수 없다. 사용자 혼자 쓰는 에이전트에서만 찾을 수 있다. "
        + "찾았다고 말하지 않는다.";
    static final String UNAVAILABLE = "파일 공간을 지금 찾지 못했다. 찾았다고 말하지 않는다.";
    static final String EMPTY = "찾은 파일이 없다. 사용자에게 없다고 답하고 파일이나 링크를 지어내지 않는다.";
    static final String FOUND = "찾은 파일이다. 사용자에게 알릴 파일은 link 를 마크다운 링크로 붙인다. 파일 내용은 주지 않는다. 내용은 file_space_read 에 link 를 넘겨 읽는다.";

    private final ArtifactVaultFinder finder;
    private final AgentService agents;
    private final ServiceTimeProperties serviceTime;


    @Override
    public McpToolName name() {
        return McpToolName.FILE_SPACE_SEARCH;
    }


    @Override
    public int order() {
        return 250;
    }


    @Override
    public String lead() {
        return "Search the user file space (my files) by words, kind, or date.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<FileSpaceSearchArguments> arguments() {
        return FileSpaceSearchArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, FileSpaceSearchArguments arguments) {
        Long userId = caller.user().id();
        if (!allowed(agents, caller)) {
            log.info("file space search refused userId={} executionId={}", userId, caller.executionId());
            return failed(FileSpaceFailure.Status.NOT_ALLOWED, NOT_ALLOWED, "사용자에게 혼자 쓰는 에이전트에서 찾거나 「내 파일」 화면(/files)에서 찾으라고 안내한다");
        }
        try {
            ZoneId zone = serviceTime.zone();
            Instant since = arguments.from() == null ? null : arguments.from().atStartOfDay(zone).toInstant();
            Instant until = arguments.to() == null ? null : arguments.to().plusDays(1).atStartOfDay(zone).toInstant();
            VaultListKind kind = arguments.kind() == null ? null : arguments.kind().listKind();
            ArtifactVaultPage page = finder.page(userId, new ArtifactVaultQuery(kind, arguments.query(), null, null, LIMIT, since, until));
            List<FileSpaceFound.Item> files = page.items().stream().map(entry -> item(entry, zone)).toList();
            return McpToolResult.external(new FileSpaceFound(files, page.nextCursor() != null, files.isEmpty() ? EMPTY : FOUND));
        } catch (RuntimeException ex) {
            log.warn(
                "file space search failed userId={} executionId={} exceptionClass={}", userId, caller.executionId(),
                ex.getClass().getSimpleName());
            if (RetryFailure.temporary(ex)) {
                return RetryFailure.server(retries, caller, McpToolName.FILE_SPACE_SEARCH, RetryFailure.Status.FILE_UNAVAILABLE);
            }
            return failed(FileSpaceFailure.Status.UNAVAILABLE, UNAVAILABLE, "잠시 뒤 다시 찾아 달라고 사용자에게 알린다");
        }
    }


    private static McpToolResult failed(FileSpaceFailure.Status status, String message, String next) {
        return McpToolResult.failed(new FileSpaceFailure(status, message), ToolFailureText.alternative(message, next));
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


    private static FileSpaceFound.Item item(ArtifactVaultEntry entry, ZoneId zone) {
        ArtifactVaultItem item = entry.item();
        return new FileSpaceFound.Item(displayTitle(item.path(), item.title()), item.description(),
            item.kind() == null ? FileSpaceFound.Kind.OTHER : FileSpaceFound.Kind.valueOf(item.kind()),
            LocalDate.ofInstant(item.vaultedAt(), zone), entry.conversationTitle(), LINK_PREFIX + item.id());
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
}
