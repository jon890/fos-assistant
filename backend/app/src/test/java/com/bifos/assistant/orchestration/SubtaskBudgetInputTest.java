package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.orchestration.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.domain.type.PurchaseScope;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 구매를 맡은 하위 작업이 Hermes 로 보내는 첫 입력에 예산 읽기 지시가 들어가는지 본다(docs/features/connectors/purchase-budget/spec.md). */
@BackendIntegrationTest
class SubtaskBudgetInputTest extends SubtaskTestSupport {

    private static final String READ = "그 도구를 직접 한 번 불러 이번 달 예산 요약을 읽는다";


    @ParameterizedTest
    @CsvSource({"BUY,true", "PREPARE,true", "LOOKUP,false"})
    @DisplayName("구매나 주문서 준비를 맡은 하위 작업의 첫 입력에는 예산을 직접 읽는 지시가 한 번 들어가고, 찾기만 맡은 작업에는 없다")
    void firstInputCarriesBudgetRead(PurchaseScope scope, boolean attached) {
        String mark = "[예산 " + scope + "]";

        create(originTurn(), new NewSubtask("화장지", worker.id(), mark + " 화장지를 맡는다", List.of(), List.of(), scope));
        eventually(() -> submitted(mark), "하위 작업의 첫 실행을 보낸다");

        assertThat(stub().received()).filteredOn(command -> command.input().contains(mark) && !command.input().contains(RESULT_ANSWER))
            .singleElement().satisfies(command -> assertThat(command.input().split(READ, -1)).hasSize(attached ? 2 : 1));
    }
}
