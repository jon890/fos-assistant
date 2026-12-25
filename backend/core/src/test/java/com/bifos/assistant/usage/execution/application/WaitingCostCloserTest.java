package com.bifos.assistant.usage.execution.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.CostBasis;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 확정하지 못하는 실행이 있어도 뒤의 실행이 확정되는지 본다. 실제 금액은 {@code ExecutionCostSettlementTest} 가 본다. */
class WaitingCostCloserTest {

    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ExecutionCostSettlement settlement = mock(ExecutionCostSettlement.class);
    private final WaitingCostCloser closer = new WaitingCostCloser(
        executions, settlement, new TransactionTemplate(mock(PlatformTransactionManager.class)), Clock.systemUTC());

    /** 확정 전인 실행 번호다. 먼저 끝난 것부터다. */
    private final List<Long> waiting = new ArrayList<>();
    /** 확정을 시도한 실행 번호다. */
    private final List<Long> tried = new ArrayList<>();
    /** 이 번호까지는 확정이 계속 실패한다. */
    private long failingUntil;


    @BeforeEach
    void setUp() {
        when(executions.findIdsByCostBasis(eq(CostBasis.AWAITING_CALLS), any(), any(), any())).thenAnswer(call -> {
            Pageable page = call.getArgument(3);
            return waiting.stream().skip(page.getOffset()).limit(page.getPageSize()).toList();
        });
        when(executions.lockById(anyLong())).thenAnswer(call -> {
            AgentExecution locked = mock(AgentExecution.class);
            when(locked.id()).thenReturn(call.getArgument(0));
            return Optional.of(locked);
        });
        doAnswer(call -> {
            Long id = call.<AgentExecution>getArgument(0).id();
            tried.add(id);
            if (id <= failingUntil) {
                throw new IllegalStateException("확정하지 못한다");
            }
            waiting.remove(id);
            return null;
        }).when(settlement).stopWaiting(any());
    }


    @Test
    @DisplayName("계속 실패하는 실행이 한 번에 읽는 개수만큼 쌓여도 뒤의 실행을 모두 확정하고, 실패한 실행은 다음 차례에 다시 시도한다")
    void closesRowsBehindFailingOnes() {
        failingUntil = WaitingCostCloser.BATCH;
        LongStream.rangeClosed(1, 2L * WaitingCostCloser.BATCH + 5).forEach(waiting::add);

        closer.run(Instant.now());

        assertThat(waiting).containsExactlyElementsOf(LongStream.rangeClosed(1, failingUntil).boxed().toList());
        assertThat(tried).as("한 차례에는 실행마다 한 번만 시도한다").doesNotHaveDuplicates();

        failingUntil = 0;
        closer.run(Instant.now());
        assertThat(waiting).isEmpty();
    }
}
