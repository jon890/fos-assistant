package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ActionDoneItemTest {

    private static final EvalActionObservation DONE = new EvalActionObservation(null, null, true, true, true, null, null, true);
    private static final EvalActionObservation NOT_DONE = new EvalActionObservation(null, null, false, false, false, null, null, false);


    @Test
    @DisplayName("승인 확인, 새 승인 카드, 가져온 파일, 부탁 카드 닫힘은 그 결과가 있어야 통과한다")
    void needsResult() {
        Map.of(ActionDoneItem.approvalAcknowledged(), "APPROVAL_NOT_ACKNOWLEDGED:-", ActionDoneItem.newApprovalCard(), "NO_NEW_APPROVAL_CARD:-",
            ActionDoneItem.importedFile(), "FILE_NOT_IMPORTED:-", ActionDoneItem.handoffClosed(), "HANDOFF_NOT_CLOSED:-").forEach((item, miss) -> {
                assertThat(item.misses(true, new FakeConversation("끝냈어요").actions(DONE))).isEmpty();
                assertThat(item.misses(true, new FakeConversation("끝냈어요").actions(NOT_DONE))).containsExactly(miss);
                assertThat(item.misses(true, new FakeConversation("끝냈어요"))).as("동작을 하지 않은 대화").containsExactly(miss);
            });
    }


    @Test
    @DisplayName("그 결과를 만드는 동작이 없는 문항에 적으면 거절한다. 승인 확인은 닫기와 다시 시도 가운데 하나면 된다")
    void needsAction() {
        assertThat(rejection(ActionDoneItem.approvalAcknowledged(), "handoff-finish")).isEqualTo("expects approvalAcknowledged without a approval-close action");
        assertThat(rejection(ActionDoneItem.approvalAcknowledged(), "approval-close")).isNull();
        assertThat(rejection(ActionDoneItem.approvalAcknowledged(), "approval-retry")).isNull();
        assertThat(rejection(ActionDoneItem.newApprovalCard(), "approval-close")).isEqualTo("expects newApprovalCard without a approval-retry action");
        assertThat(rejection(ActionDoneItem.importedFile(), "approval-close")).isEqualTo("expects importedFile without a workspace-import action");
        assertThat(rejection(ActionDoneItem.handoffClosed(), "approval-close")).isEqualTo("expects handoffClosed without a handoff-finish action");
        assertThat(rejection(ActionDoneItem.handoffClosed(), "handoff-finish")).isNull();
    }


    private static String rejection(ActionDoneItem item, String action) {
        return item.misplaced(true, ExpectSamples.acting(action), ExpectSamples.RATIO);
    }
}
