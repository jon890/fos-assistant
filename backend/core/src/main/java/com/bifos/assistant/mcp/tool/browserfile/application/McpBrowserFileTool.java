package com.bifos.assistant.mcp.tool.browserfile.application;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserReceivedFiles;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.domain.BrowserFileLink.Latest;
import com.bifos.assistant.browser.domain.BrowserFileLink.ReceivedFile;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactKept;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 브라우저가 방금 받은 파일을 요청자의 「내 파일」 에 넣고 답 아래 파일 줄로 보이게 하는 MCP 도구다(docs/features/browser/browser-files/design.md).
 *
 * <p>주인과 대화는 origin 실행에서만 정한다. 결과에는 파일의 이름, 형식, 크기만 있고 내용은 없다. 이름에 개인 정보가 들 수 있어 로그에 적지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpBrowserFileTool {

    public static final String NAME = "browser_file_save";
    private static final String TITLE = "title";
    private static final Set<String> ARGUMENTS = Set.of(TITLE);
    /** 자동 보관이 도는 동안 바로 거절되지 않게 보관 자리를 기다리는 시간이다. */
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final JsonMapper JSON = JsonMapper.builder().build();


    /** 저장하지 못한 까닭이다. 도구 결과에 이름 그대로 나간다. */
    @RequiredArgsConstructor
    private enum Reason {
        NO_FILE("브라우저가 받은 파일이 없다"),
        DOWNLOADING("브라우저가 아직 파일을 받고 있다"),
        UNSUPPORTED_TYPE("받지 않는 형식이거나 파일 내용이 형식과 맞지 않는다. 받는 형식은 그림, 문서(HTML, CSS, MD, TXT, PDF, DOCX, PPTX), 표(CSV, TSV, XLSX)다"),
        TOO_LARGE("파일이 25MB 상한을 넘는다"),
        QUOTA_FULL("사용자의 파일 공간 용량이 찼다. 사용자가 「내 파일」 에서 파일을 지워야 한다"),
        UNAVAILABLE("지금은 저장할 수 없다");


        private final String text;
    }


    private final BrowserAgentControl control;
    private final BrowserToolAccess access;
    private final BrowserReceivedFiles files;
    private final ArtifactPutFiles putFiles;


    /** 아는 인자만 있고 제목이 글자인가. */
    public static boolean accepts(JsonNode arguments) {
        JsonNode title = arguments.get(TITLE);
        return ARGUMENTS.containsAll(arguments.propertyNames()) && (title == null || title.isNull() || title.isString());
    }


    /** 가장 최근에 받은 파일을 요청자의 「내 파일」 에 넣는다. */
    public Map<String, Object> save(McpCaller caller, JsonNode arguments) {
        Long conversationId = caller.originExecution().conversationId();
        if (conversationId == null) {
            // 대화 밖 실행은 파일을 보일 답이 없다
            return McpToolService.failure(McpToolService.INVALID_CONTEXT);
        }
        Optional<Map<String, Object>> readOnly = access.readOnlyScope(caller, "파일을 저장하지 않았다");
        if (readOnly.isPresent()) {
            return readOnly.get();
        }
        AgentControlStatus status = control.status(caller.user());
        if (!status.allowed()) {
            return McpToolService.jsonFailure(access.refusal(caller, status), ToolFailureText.askUser(status.name().toLowerCase(Locale.ROOT)));
        }
        Optional<Map<String, Object>> notYourTurn = access.turn(caller);
        if (notYourTurn.isPresent()) {
            return notYourTurn.get();
        }
        JsonNode title = arguments.get(TITLE);
        return saveLatest(caller, conversationId, title == null || title.isNull() ? null : title.asString());
    }


    private Map<String, Object> saveLatest(McpCaller caller, Long conversationId, String title) {
        Long userId = caller.user().id();
        BrowserKey browserKey = caller.browserKey();
        ReceivedFile file = null;
        try {
            Latest latest = files.latest(browserKey);
            if (latest.file().isEmpty()) {
                return failure(caller, latest.downloading() ? Reason.DOWNLOADING : Reason.NO_FILE);
            }
            file = latest.file().get();
            // 저장할 수 없는 파일은 브라우저에서 옮겨 오지 않는다
            Reason refused = !putFiles.accepts(file.name()) ? Reason.UNSUPPORTED_TYPE : file.size() > putFiles.maxFileBytes() ? Reason.TOO_LARGE : null;
            if (refused != null) {
                files.remove(browserKey, file);
                return failure(caller, refused);
            }
            ArtifactKept kept = putFiles.putFromBrowser(userId, conversationId, file.name(), files.read(browserKey, file), title, WAIT);
            files.remove(browserKey, file);
            return McpToolService.success(success(kept, file, latest.remaining()));
        } catch (ApiException ex) {
            Reason reason = reasonOf(ex);
            // 다시 해도 저장할 수 없는 파일만 지운다. 용량이 차거나 잠깐 막힌 파일은 다시 부를 수 있게 남긴다
            if (reason == Reason.UNSUPPORTED_TYPE) {
                files.remove(browserKey, file);
            }
            return failure(caller, reason);
        } catch (RuntimeException ex) {
            log.warn("browser file save failed userId={} executionId={} exceptionClass={}", userId, caller.executionId(), ex.getClass().getSimpleName());
            return failure(caller, Reason.UNAVAILABLE);
        }
    }


    private static Reason reasonOf(ApiException ex) {
        if (ex.code() == ErrorCode.ARTIFACT_VAULT_UNSUPPORTED) {
            return Reason.UNSUPPORTED_TYPE;
        }
        return ex.code() == ErrorCode.ARTIFACT_VAULT_FULL ? Reason.QUOTA_FULL : Reason.UNAVAILABLE;
    }


    private static String success(ArtifactKept kept, ReceivedFile file, int remaining) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("saved", true);
        body.put("already", kept.already());
        body.put("name", file.name());
        body.put("type", file.name().substring(file.name().lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
        body.put("bytes", file.size());
        body.put("remaining", remaining);
        body.put("message", "사용자의 파일 공간(내 파일)에 저장했다. 답 아래 파일 줄에서 사용자가 내려받는다. 파일 내용은 읽지 않았으므로 내용을 아는 것처럼 말하지 않는다."
            + (remaining > 0 ? " 브라우저가 받은 다른 파일이 남아 있다. 사용자가 그 파일도 원했으면 다시 부른다." : ""));
        return JSON.writeValueAsString(body);
    }


    private static Map<String, Object> failure(McpCaller caller, Reason reason) {
        log.info("browser file save refused userId={} executionId={} reason={}", caller.user().id(), caller.executionId(), reason);
        String message = "파일을 저장하지 못했다. 까닭: " + reason.name() + ". " + reason.text + ". 사용자에게 저장했다고 말하지 않는다.";
        return McpToolService.failure(switch (reason) {
            case NO_FILE -> ToolFailureText.alternative(message, "browser_page_read 로 화면을 읽고 내려받기나 인쇄 단추를 누른 뒤 다시 부른다. 이미 눌렀는데도 없으면 파일을 받지 못했다고 알린다");
            case DOWNLOADING -> ToolFailureText.alternative(message, "내려받기를 다시 누르지 않고 이 도구를 다시 부른다");
            case UNSUPPORTED_TYPE -> ToolFailureText.alternative(message, "화면에 다른 형식으로 받는 단추가 있으면 그것으로 받고, 없으면 사용자에게 알린다");
            case TOO_LARGE, QUOTA_FULL -> ToolFailureText.askUser(message);
            case UNAVAILABLE -> ToolFailureText.alternative(message, McpToolService.SERVER_FAILURE_NEXT);
        });
    }


    public McpToolDeclaration declaration() {
        return new McpToolDeclaration(
            NAME, "Give the user the file just downloaded or printed in the browser.",
            "사용자의 브라우저가 방금 받은 파일 하나를 사용자의 파일 공간(내 파일)에 저장하고 답 아래 파일 줄로 보인다. 사용자가 증명서나 명세서 같은 파일을 달라고 했으면, "
                + "화면의 내려받기 단추를 누른 뒤 이 도구를 부른다. 내려받기가 없고 인쇄 단추만 있으면 인쇄를 누른다. 인쇄 창 대신 PDF 파일이 만들어지므로 이어서 이 도구를 부른다. "
                + "파일 주소를 연 뒤 화면이 바뀌지 않았거나 열지 못했다고 해도 파일은 받았을 수 있으니 이 도구로 확인한다. 받은 파일은 10분 뒤 지워지므로 받은 바로 뒤에 부른다. "
                + "결과는 파일 이름과 형식, 크기뿐이고 내용은 읽지 않는다. title 에 짧은 한국어 제목을 붙인다. 사용자가 원하지 않은 파일은 저장하지 않는다.",
            Map.of(
                "type", "object",
                "additionalProperties", false,
                "properties", Map.of(TITLE, Map.of("type", "string"))),
            McpToolRule.NOT_IN_CHECK);
    }
}
