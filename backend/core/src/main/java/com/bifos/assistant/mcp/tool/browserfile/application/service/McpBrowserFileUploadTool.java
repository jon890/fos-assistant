package com.bifos.assistant.mcp.tool.browserfile.application.service;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.LoginBoundary;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.browserfile.application.dto.BrowserFileUploadArguments;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceSearch;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 요청자의 「내 파일」 이나 이 대화에 올린 파일을 지금 브라우저 화면의 파일 칸에 넣는 MCP 도구다(docs/features/browser/browser-files/design.md 의 "올리기").
 *
 * <p>파일을 먼저 주인의 것인지 확인해 읽고, 화면은 {@code browser_page_act} 와 같은 판정을 지난 뒤에만 만진다. 파일의 이름과 내용, 사이트 주소는 로그에
 * 남기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpBrowserFileUploadTool implements McpTool<BrowserFileUploadArguments> {

    /** 한 번에 올리는 파일의 합계 상한이다. 브라우저 서비스가 사본을 함께 두는 상한({@code upload-copies.ts} 의 {@code MAX_COPY_BYTES})과 같다. */
    private static final int MAX_TOTAL_BYTES = 20 * 1024 * 1024;


    /** 화면을 만지기 전에 올리지 않은 까닭이다. 도구 결과에 이름 그대로 나간다. */
    @RequiredArgsConstructor
    private enum Reason {
        VIEW_ONLY("예약 작업에서 이어진 답이라서 파일을 바깥으로 보낼 수 없다"),
        NOT_ALLOWED("여러 사람이 함께 쓰는 에이전트라서 사용자의 파일을 쓸 수 없다"),
        INVALID_FILE("files 에 내 파일의 link 나 attachment:번호 가 아닌 값이 있다"),
        NOT_FOUND("그 파일을 찾지 못했다. 지웠거나 없는 파일이다"),
        ATTACHMENT_GONE("이 대화에 올린 파일을 지웠거나 보관이 끝나 더는 읽을 수 없다"),
        TOO_LARGE("파일이 합쳐서 20MB 를 넘는다"),
        UNAVAILABLE("지금은 파일을 읽을 수 없다");


        private final String text;
    }


    private final AgentService agents;
    private final UnattendedOrigins origins;
    private final BrowserUploadSource source;
    private final McpBrowserTabTools pages;
    private final LoginBoundary boundary;


    @Override
    public McpToolName name() {
        return McpToolName.BROWSER_FILE_UPLOAD;
    }


    @Override
    public int order() {
        return 576;
    }


    @Override
    public Set<McpToolRule> rules() {
        // 물어볼 사람이 없는 실행에서는 사용자의 파일을 밖으로 내보내지 않는다(browser-files 스펙 REQ17)
        return Set.of(McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY);
    }


    @Override
    public Class<BrowserFileUploadArguments> arguments() {
        return BrowserFileUploadArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, BrowserFileUploadArguments arguments) {
        Long conversationId = caller.originExecution().conversationId();
        if (conversationId == null) {
            return McpToolResult.failed(McpToolService.INVALID_CONTEXT);
        }
        // 예약 작업에서 이어진 답은 사람이 없는 실행이 아니어도 바깥 서비스를 보기만 한다. file_space_send 와 같은 판정이다
        if (origins.viewOnly(caller.executionId())) {
            return failure(caller, Reason.VIEW_ONLY);
        }
        if (McpFileSpaceSearch.usable(agents, caller).isEmpty()) {
            return failure(caller, Reason.NOT_ALLOWED);
        }
        List<UploadFile> files = new ArrayList<>();
        try {
            int total = 0;
            for (String link : arguments.files()) {
                Optional<UploadFile> file = source.open(caller, conversationId, link);
                if (file.isEmpty()) {
                    return failure(caller, Reason.INVALID_FILE);
                }
                total += file.get().body().length;
                if (total > MAX_TOTAL_BYTES) {
                    return failure(caller, Reason.TOO_LARGE);
                }
                files.add(file.get());
            }
        } catch (ApiException ex) {
            return failure(caller, reasonOf(ex));
        } catch (RuntimeException ex) {
            log.warn("browser file upload read failed userId={} executionId={} exceptionClass={}", caller.user().id(), caller.executionId(),
                ex.getClass().getSimpleName());
            return failure(caller, Reason.UNAVAILABLE);
        }
        return boundary.withoutIdentity(caller, pages.upload(caller, arguments.ref(), files));
    }


    private static Reason reasonOf(ApiException ex) {
        if (ex.code() == ErrorCode.ATTACHMENT_GONE) {
            return Reason.ATTACHMENT_GONE;
        }
        return ex.code() == ErrorCode.ARTIFACT_NOT_FOUND || ex.code() == ErrorCode.CONVERSATION_NOT_FOUND ? Reason.NOT_FOUND : Reason.UNAVAILABLE;
    }


    private static McpToolResult failure(McpCaller caller, Reason reason) {
        log.info("browser file upload refused userId={} executionId={} reason={}", caller.user().id(), caller.executionId(), reason);
        String message = "파일을 올리지 않았다. 까닭: " + reason.name() + ". " + reason.text + ". 사용자에게 올렸다고 말하지 않는다.";
        return McpToolResult.failed(switch (reason) {
            case VIEW_ONLY -> ToolFailureText.alternative(message, "다음 대화에서 사용자가 직접 부탁하면 올리겠다고 안내한다");
            case NOT_ALLOWED -> ToolFailureText.alternative(message, "사용자에게 혼자 쓰는 에이전트에서 부탁하라고 안내한다");
            case INVALID_FILE -> ToolFailureText.alternative(message, "file_space_search 로 찾아 받은 link 를 그대로 넘기거나, 이 대화에 올린 파일이면 attachment:번호 로 적는다");
            case NOT_FOUND -> ToolFailureText.alternative(message, "file_space_search 로 다시 찾는다. 그래도 없으면 사용자에게 파일을 이 대화에 올려 달라고 한다");
            case ATTACHMENT_GONE -> ToolFailureText.alternative(message, "사용자에게 파일을 이 대화에 다시 올려 달라고 한다");
            case TOO_LARGE -> ToolFailureText.alternative(message, "여러 개면 나눠 올린다. 하나가 넘으면 사용자에게 알리고 browser_handoff 로 화면을 넘겨 직접 올리게 한다");
            case UNAVAILABLE -> ToolFailureText.alternative(message, McpToolService.SERVER_FAILURE_NEXT);
        });
    }
}
