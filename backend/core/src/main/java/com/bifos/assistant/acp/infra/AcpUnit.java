package com.bifos.assistant.acp.infra;

import com.bifos.assistant.acp.config.AcpProperties;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunImage;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 격리 단위 하나의 런타임 프로세스와 그 위의 ACP 세션이다.
 *
 * <p>세션마다 prompt 는 한 번에 하나만 돈다. 런타임이 보내는 {@code session/update} 는 세션 번호로 도는 실행을 찾아 넘기고, 도는
 * 실행이 없을 때 온 것(세션을 다시 불러올 때 런타임이 되풀이해 보내는 앞 대화)은 버린다.
 */
@Slf4j
final class AcpUnit implements AcpListener {

    /** 지침을 메시지 앞에 붙일 때 쓰는 구분 머리다. 런타임이 세션에 지침을 따로 받는 표준이 ACP 에 없다. */
    /** 런타임이 우리에게 부르는 메서드 이름이다. */
    private static final String UPDATE = "session/update";
    private static final String REQUEST_PERMISSION = "session/request_permission";
    static final String INSTRUCTIONS_LABEL = "[지침]\n";
    static final String MESSAGE_LABEL = "\n\n[메시지]\n";

    private final AcpProperties.Launch launch;
    private final Duration handshakeTimeout;
    private final JsonMapper mapper;
    /** 이 단위의 프로세스와 잇는 연결이다. 살아 있는지와 닫기는 부르는 쪽이 이 연결에 묻는다. */
    final AcpConnection connection;
    private final Runnable onClosed;
    /** 이 프로세스가 열었거나 불러온 세션이다. */
    private final Set<String> open = ConcurrentHashMap.newKeySet();
    /** 세션마다 지금 도는 실행이다. */
    private final Map<String, AcpRun> active = new ConcurrentHashMap<>();
    /** 세션마다 마지막으로 보낸 지침의 해시다. 같으면 다시 붙이지 않는다. */
    private final Map<String, Integer> sentInstructions = new ConcurrentHashMap<>();
    private boolean imageCapable;
    private boolean loadCapable;


    AcpUnit(AcpProperties.Launch launch, AcpTransport transport, Duration handshakeTimeout, JsonMapper mapper,
        Runnable onClosed) {
        this.launch = launch;
        this.handshakeTimeout = handshakeTimeout;
        this.mapper = mapper;
        this.onClosed = onClosed;
        this.connection = new AcpConnection(transport, mapper, this);
    }


    /** 프로토콜 버전과 능력을 주고받는다. 파일과 터미널은 우리가 맡지 않는다고 알린다. */
    void initialize() {
        ObjectNode params = mapper.createObjectNode().put("protocolVersion", 1);
        params.putObject("clientCapabilities").put("terminal", false)
            .putObject("fs").put("readTextFile", false).put("writeTextFile", false);
        params.putObject("clientInfo").put("name", "fos-assistant").put("version", "1");
        JsonNode capabilities = call("initialize", params).path("agentCapabilities");
        imageCapable = capabilities.path("promptCapabilities").path("image").asBoolean(false);
        loadCapable = capabilities.path("loadSession").asBoolean(false);
    }


    boolean acceptsImages() {
        return imageCapable || launch.imageAsResource();
    }


    /**
     * 이어 갈 세션을 연다. 이 프로세스가 아는 세션이면 그대로 쓰고, 모르면 불러오고, 불러오지 못하면 새로 만든다.
     *
     * @param known 앞 turn 이 이 런타임에서 받은 세션 번호. 처음이거나 다른 런타임의 번호였으면 null
     */
    AcpSession session(String known, String unit) {
        if (known != null && open.contains(known)) {
            return new AcpSession(known, false);
        }
        String cwd = launch.cwd() == null ? "" : launch.cwd().replace(ProcessAcpLauncher.UNIT_PLACEHOLDER, unit);
        ObjectNode params = mapper.createObjectNode().put("cwd", cwd);
        params.putArray("mcpServers");
        if (known != null && loadCapable) {
            try {
                call("session/load", params.deepCopy().put("sessionId", known));
                open.add(known);
                return new AcpSession(known, false);
            } catch (AcpException ex) {
                if (ex.getCode() == null) {
                    throw ex;
                }
                log.info("ACP 세션을 다시 불러오지 못해 새 세션으로 돈다 code={}", ex.getCode());
            }
        }
        String created = call("session/new", params).path("sessionId").asString("");
        if (created.isEmpty()) {
            throw new AcpException(null, "the runtime did not return a session id");
        }
        open.add(created);
        return new AcpSession(created, known != null);
    }


    /**
     * prompt 를 보내고 돌아온다. 답은 나중에 {@code run} 을 끝낸다.
     *
     * <p>보내기 전에 프로세스가 이미 죽어 있었으면 실행을 끝내지 않고 {@link AcpException} 을 던진다. 부르는 쪽이 프로세스를 다시 띄워
     * 한 번 더 보낸다.
     */
    void prompt(AcpRun run, String sessionId, RunCommand command) {
        ObjectNode params = mapper.createObjectNode().put("sessionId", sessionId);
        ArrayNode prompt = params.putArray("prompt");
        prompt.addObject().put("type", "text").put("text", textOf(sessionId, command));
        int index = 0;
        for (RunImage image : command.images()) {
            addImage(prompt, image, ++index);
        }
        active.put(sessionId, run);
        run.onCancel(() -> connection.notify("session/cancel", mapper.createObjectNode().put("sessionId", sessionId)));
        CompletableFuture<JsonNode> sent = connection.request("session/prompt", params);
        if (sent.isCompletedExceptionally() && !connection.alive()) {
            active.remove(sessionId, run);
            throw new AcpException(null, "the runtime process ended before the prompt was sent");
        }
        sent.whenComplete((response, error) -> {
            active.remove(sessionId, run);
            run.finish(response, error);
        });
    }


    @Override
    public void onNotification(String method, JsonNode params) {
        if (!UPDATE.equals(method)) {
            return;
        }
        AcpRun run = active.get(params.path("sessionId").asString(""));
        if (run != null) {
            run.update(params.path("update"));
        }
    }


    /**
     * 런타임이 묻는 권한은 모두 거절한다. 승인 카드가 들어오기 전까지 묻지 않고 돌리는 길을 열지 않는다(스펙 REQ10).
     *
     * <p>거절 선택지가 있으면 그것을 고르고, 없으면 취소로 답한다. 파일과 터미널 요청은 능력을 알리지 않았으므로 모르는 요청으로 답한다.
     */
    @Override
    public JsonNode onRequest(String method, JsonNode params) {
        if (!REQUEST_PERMISSION.equals(method)) {
            return null;
        }
        AcpRun run = active.get(params.path("sessionId").asString(""));
        if (run != null) {
            run.permissionDenied(params.path("toolCall"));
        }
        ObjectNode result = mapper.createObjectNode();
        ObjectNode outcome = result.putObject("outcome");
        String reject = null;
        for (JsonNode option : params.path("options")) {
            AcpPermissionKind kind = AcpPermissionKind.of(option.path("kind").asString(""));
            if (kind == AcpPermissionKind.REJECT_ONCE || reject == null && kind == AcpPermissionKind.REJECT_ALWAYS) {
                reject = option.path("optionId").asString(null);
            }
        }
        if (reject == null) {
            outcome.put("outcome", "cancelled");
        } else {
            outcome.put("outcome", "selected").put("optionId", reject);
        }
        return result;
    }


    @Override
    public void onClosed() {
        onClosed.run();
        AcpException gone = new AcpException(null, "the runtime process ended");
        active.values().forEach(run -> run.finish(null, gone));
        active.clear();
    }


    /** 지침은 세션의 첫 메시지와 지침이 바뀐 메시지 앞에만 붙인다. */
    private String textOf(String sessionId, RunCommand command) {
        String instructions = command.instructions();
        String input = command.input() == null ? "" : command.input();
        if (instructions == null || instructions.isBlank()
            || Objects.equals(sentInstructions.put(sessionId, instructions.hashCode()), instructions.hashCode())) {
            return input;
        }
        return INSTRUCTIONS_LABEL + instructions + MESSAGE_LABEL + input;
    }


    private void addImage(ArrayNode prompt, RunImage image, int index) {
        String url = image.dataUrl();
        int comma = url == null ? -1 : url.indexOf(',');
        if (comma < 0 || !url.startsWith("data:")) {
            return;
        }
        String mimeType = url.substring("data:".length(), comma).replace(";base64", "");
        String data = url.substring(comma + 1);
        if (image.label() != null && !image.label().isBlank()) {
            prompt.addObject().put("type", "text").put("text", image.label());
        }
        if (launch.imageAsResource() && !imageCapable) {
            String extension = mimeType.substring(mimeType.indexOf('/') + 1);
            prompt.addObject().put("type", "resource").putObject("resource")
                .put("uri", "file:///image-" + index + "." + extension).put("mimeType", mimeType).put("blob", data);
        } else {
            prompt.addObject().put("type", "image").put("mimeType", mimeType).put("data", data);
        }
    }


    private JsonNode call(String method, JsonNode params) {
        try {
            return connection.request(method, params).get(handshakeTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException ex) {
            throw ex.getCause() instanceof AcpException acp ? acp : new AcpException(method + " failed", ex.getCause());
        } catch (TimeoutException ex) {
            connection.close();
            throw new AcpException(method + " timed out", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AcpException(method + " was interrupted", ex);
        }
    }
}
