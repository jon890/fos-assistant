package com.bifos.assistant.mcp.server.presentation;

import com.bifos.assistant.agent.domain.AgentToolPolicy;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator.ValidationResponse;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpSchema.InitializeRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import io.modelcontextprotocol.spec.ProtocolVersions;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * 공식 MCP SDK 의 상태 없는 서버다. JSON-RPC 를 읽고, 메서드를 나누고, 연결을 맺는 답과 도구 목록과 도구 결과의 모양을 만드는 일은 SDK 가 한다.
 *
 * <p>HTTP 는 SDK 가 정한 전송의 자리({@link McpStatelessServerTransport})로 컨트롤러가 잇는다. SDK 의 HTTP 전송은 답을 JSON 으로만 주거나 모르는 세션을 404 로
 * 거절해, 서버가 다시 뜬 뒤 끊기지 않은 연결에 목록이 바뀐 것을 답과 함께 알릴 수 없다.
 *
 * <p>SDK 의 서버는 만들 때 받은 도구 정의를 쥔다. 우리 정의는 설정과 지시문을 따라 요청마다 달라질 수 있어 서버도 요청마다 만든다. 연결이나 스레드를 쥐지 않으므로 닫지 않는다.
 */
@Slf4j
@Component
public class McpSdkServer {
    private static final ServerCapabilities CAPABILITIES = ServerCapabilities.builder().tools(true).build();

    private final McpJsonMapper json;
    private final String version;


    public McpSdkServer(BuildProperties build, JsonMapper json) {
        this.json = new JacksonMcpJsonMapper(json);
        this.version = build.getVersion();
    }


    /**
     * 본문을 JSON-RPC 메시지로 읽는다. 예외의 글에 본문이 들어 있을 수 있으므로 로그에 남기지 않는다.
     *
     * @throws IOException JSON 객체가 아닐 때
     * @throws RuntimeException JSON 이지만 JSON-RPC 메시지가 아닐 때
     */
    public JSONRPCMessage read(String body) throws IOException {
        return McpSchema.deserializeJsonRpcMessage(json, body);
    }


    /**
     * 요청 하나에 답한다. 부른 스레드에서 끝까지 돌아 로그 칸과 보안 문맥이 이어진다.
     *
     * <p>SDK 는 예외의 글을 그대로 답하고 로그에도 남긴다. 그 글에는 클래스 이름과 보낸 값이 들어 있을 수 있어, 예외가 SDK 에 닿기 전에 여기서 고정된 글로 바꾼다.
     *
     * @param tools 이 요청에 보일 도구의 {@code name}, {@code description}, {@code inputSchema}
     * @param call 도구를 부르고 {@code content} 와 {@code isError} 를 돌려주는 일
     */
    public JSONRPCResponse answer(JSONRPCRequest request, List<Map<String, Object>> tools, Function<CallToolRequest, Map<String, Object>> call) {
        try {
            checkParams(request);
            Connection connection = new Connection();
            McpServer.sync(connection).serverInfo(AgentToolPolicy.CONTROL_PLANE_MCP, version).capabilities(CAPABILITIES).jsonMapper(json).immediateExecution(true)
                // 틀린 인자에는 등록부가 고칠 방법을 붙여 답한다. SDK 의 검사는 그 글 없이 먼저 거절한다
                .validateToolInputs(false).jsonSchemaValidator((schema, content) -> ValidationResponse.asValid(null))
                .tools(tools.stream().map(tool -> new SyncToolSpecification(json.convertValue(tool, Tool.class), (context, asked) -> result(call, asked))).toList())
                .build();
            return connection.handler.handleRequest(McpTransportContext.EMPTY, request).block();
        } catch (RuntimeException ex) {
            return JSONRPCResponse.error(request.id(), failed(ex).getJsonRpcError());
        }
    }


    /** SDK 가 읽을 칸을 같은 모양으로 먼저 읽는다. SDK 안에서 읽다 실패하면 보낸 값이 든 예외가 로그에 남는다. */
    private void checkParams(JSONRPCRequest request) {
        switch (request.method()) {
            case McpSchema.METHOD_INITIALIZE -> Objects.requireNonNull(json.convertValue(request.params(), InitializeRequest.class));
            case McpSchema.METHOD_TOOLS_CALL -> Objects.requireNonNull(json.convertValue(request.params(), CallToolRequest.class));
            default -> {
                // 다른 메서드의 칸은 SDK 가 읽지 않는다
            }
        }
    }


    private CallToolResult result(Function<CallToolRequest, Map<String, Object>> call, CallToolRequest asked) {
        try {
            return json.convertValue(call.apply(asked), CallToolResult.class);
        } catch (RuntimeException ex) {
            throw failed(ex);
        }
    }


    /** 예외는 종류만 로그에 남긴다. {@link McpError} 는 SDK 가 로그 없이 그 안의 글로만 답한다. */
    private static McpError failed(RuntimeException ex) {
        log.warn("MCP 요청을 처리하지 못했다 kind={}", ex.getClass().getSimpleName());
        return McpError.builder(ErrorCodes.INTERNAL_ERROR).message("Internal error").build();
    }


    /** 컨트롤러가 받은 요청 하나를 SDK 의 서버에 잇는다. 서버는 만들어질 때 처리기를 여기에 넣는다. */
    private static final class Connection implements McpStatelessServerTransport {
        private McpStatelessServerHandler handler;


        @Override
        public void setMcpHandler(McpStatelessServerHandler handler) {
            this.handler = handler;
        }


        /** Hermes 와 실제로 맞춰 본 버전만 말한다. 올릴 때는 실제 Hermes 로 도구 목록과 호출을 다시 확인한다. */
        @Override
        public List<String> protocolVersions() {
            return List.of(ProtocolVersions.MCP_2025_03_26);
        }


        @Override
        public Mono<Void> closeGracefully() {
            return Mono.empty();
        }
    }
}
