package com.bifos.assistant.acp.infra;

import com.bifos.assistant.acp.config.AcpProperties;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.application.port.AgentRuntimeContractTest;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import com.bifos.assistant.testsupport.FakeAcpAgent;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import tools.jackson.databind.json.JsonMapper;

/** ACP 구현이 실행 port 의 계약을 지키는지 가짜 런타임으로 본다. Hermes 구현과 같은 계약 테스트를 상속한다. */
class AcpAgentRuntimeContractTest extends AgentRuntimeContractTest {

    private static final RuntimeTarget TARGET = new RuntimeTarget(RuntimeKind.ZEROCLAW, null, "user-1");

    private final FakeAcpAgent agent = new FakeAcpAgent();
    private final AcpAgentRuntime runtime = new ZeroclawAgentRuntime(
        new AcpProperties(
            true, Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5),
            Map.of(RuntimeKind.ZEROCLAW, new AcpProperties.Launch(List.of("fake"), "/work/{unit}", null, null, false, null))),
        agent, new VirtualThreadBackgroundTasks(), JsonMapper.builder().build());


    @AfterEach
    void stop() {
        runtime.shutdown();
    }


    @Override
    protected AgentRuntime runtime() {
        return runtime;
    }


    @Override
    protected RuntimeTarget target() {
        return TARGET;
    }


    @Override
    protected String runEndingWith(RunEventKind terminalKind) {
        agent.scenario(turn -> {
            turn.chunk("답");
            return switch (terminalKind) {
                case RUN_COMPLETED -> turn.end("end_turn");
                case RUN_CANCELLED -> turn.end("cancelled");
                case RUN_FAILED -> throw new FakeAcpAgent.Failure(-32603, "model call failed");
                default -> turn.die();
            };
        });
        return submit();
    }


    @Override
    protected String runWithToolDetail() {
        agent.scenario(turn -> turn
            .toolCall("call-1", "web_search_tool", TOOL_DETAIL_MARKER)
            .toolDone("call-1", "completed")
            .end("end_turn"));
        return submit();
    }


    @Override
    protected String unknownRunId() {
        return "acp-unknown";
    }


    @Override
    protected boolean supportsSteer() {
        return false;
    }


    private String submit() {
        return runtime.submit(new RunCommand(TARGET, "질문", null, null, null, null, null));
    }
}
