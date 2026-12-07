package com.bifos.assistant.orchestration;

import static com.bifos.assistant.orchestration.domain.type.SubtaskStatus.FAILED;
import static com.bifos.assistant.orchestration.domain.type.SubtaskStatus.SKIPPED;
import static com.bifos.assistant.orchestration.domain.type.SubtaskStatus.SUCCEEDED;
import static com.bifos.assistant.orchestration.domain.type.SubtaskStatus.WAITING;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 앞 결과가 필요한 하위 작업이 앞 하위 작업이 끝나면 그 결과를 받아 저절로 시작하는지 본다(multi-task-card 스펙 REQ4).
 *
 * <p>위임 결과 깨우기를 켠다. 하위 작업의 실행이 끝날 때마다 비서의 자동 turn 이 열리지 않아야 대화의 메시지 수가 그대로다. 일이 모두 끝난 뒤의
 * 결과 답은 {@code WorkResultAnswerTest} 가 본다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation-wake.enabled=true"})
class SubtaskChainTest extends SubtaskTestSupport {

    @Test
    @DisplayName("두 조회가 끝나기 전 가계부 줄은 기다리고, 끝나면 두 결과를 external-data 로 받아 시작하며 대화 메시지는 늘지 않는다")
    void startsLedgerWithBothResultsWithoutWakingAssistant() {
        AgentExecution origin = originTurn();
        long messagesBefore = messages.count();
        Long work = create(origin, step(held("[올리브영]")), step(held("[쿠팡]")), step(held("[가계부]"), 0, 1));
        eventually(() -> submitted("[올리브영]") && submitted("[쿠팡]"), "두 조회가 제출된다");
        assertThat(row(work, 2).status()).isEqualTo(WAITING);
        assertThat(row(work, 2).currentExecutionId()).isNull();

        release("[올리브영]");
        eventually(() -> row(work, 0).status() == SUCCEEDED, "첫 조회가 끝난다");
        assertThat(submitted("[가계부]")).as("한 조회만 끝났을 때").isFalse();
        release("[쿠팡]");

        eventually(() -> submitted("[가계부]"), "두 조회가 끝나면 가계부 줄이 시작한다");
        HermesRunCommand ledger = stub().received().stream()
            .filter(command -> command.input().contains("[가계부]"))
            .findFirst()
            .orElseThrow();
        assertThat(ledger.input())
            .contains("<external-data>\n[올리브영] 결과\n</external-data>")
            .contains("<external-data>\n[쿠팡] 결과\n</external-data>")
            .contains("agent_report");
        assertThat(stub().received().stream().filter(command -> command.input().contains("[올리브영] 를 한다")).findFirst().orElseThrow().input())
            .as("앞 결과가 없는 하위 작업도 보고 안내를 받는다. 바꾼 것 없는 찾아보기와 정리 일도 summary 로 부르라고 한다")
            .contains("agent_report(mcp__fos_assistant__agent_report)", "바꾼 것이 없는 찾아보기나 정리 일도 끝내기 직전에 summary 만 넣어 부른다");
        assertThat(messages.count()).as("하위 작업이 끝나는 동안 대화 메시지 수").isEqualTo(messagesBefore);
        release("[가계부]");
        eventually(() -> row(work, 2).workFinishedAt() != null, "일이 마무리된다");
    }


    @Test
    @DisplayName("앞 조회가 실패하면 가계부 줄은 시작하지 않고 SKIPPED 이며 일이 마무리된다")
    void skipsLedgerWhenLookupFails() {
        AgentExecution origin = originTurn();
        failing.add(held("[실패 조회]"));
        Long work = create(origin, step("[실패 조회]"), step("[성공 조회]"), step("[가계부 넣기]", 0, 1));

        release("[실패 조회]");

        eventually(() -> row(work, 0).workFinishedAt() != null, "일이 마무리된다");
        assertThat(statuses(work)).containsExactly(FAILED, SUCCEEDED, SKIPPED);
        assertThat(submitted("[가계부 넣기]")).isFalse();
    }
}
