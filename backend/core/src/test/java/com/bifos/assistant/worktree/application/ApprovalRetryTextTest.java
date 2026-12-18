package com.bifos.assistant.worktree.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.shared.contract.agent.WorkTreeColumnView;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.agent.WorkTreeKindView;
import com.bifos.assistant.shared.contract.agent.WorkTreeNow;
import com.bifos.assistant.shared.contract.agent.WorkTreeStep;
import com.bifos.assistant.shared.contract.agent.WorkTreeStepKindView;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import com.bifos.assistant.shared.contract.agent.WorkTreeWaitView;
import com.bifos.assistant.shared.contract.common.AgentLabelView;
import com.bifos.assistant.worktree.application.dto.ApprovalRetryTarget;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 「다시 시도」 의 대상 찾기와 사람 글이 웹이 만들던 것과 같은지 본다. 사례는 웹 node 테스트(work-tree.test.ts)의 다시 시도 글 사례를 그대로 옮겼다
 * (docs/features/admin/eval-screen-actions/design.md 의 「다시 시도」, DECISION13).
 */
class ApprovalRetryTextTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID A1 = UUID.fromString("019a0000-0000-7000-8000-0000000000a1");
    private static final UUID C1 = UUID.fromString("019a0000-0000-7000-8000-0000000000c1");
    private static final AgentLabelView SHOPPING = new AgentLabelView("shopping", "쇼핑 담당", null, null);


    @Test
    @DisplayName("승인 작업은 승인 제목과 카드 위쪽 첫 인자로 다시 해 달라고 보내고, 승인 줄이 이 대화에 없으면 작업 트리의 이름만 쓰며, 가려진 글로 막혔으면 가려지는 내용 없이를 붙인다")
    void approvalText() {
        ApprovalRetryTarget target = ApprovalRetryText.find(view(approval("장바구니 담기", "not_executable")), A1).orElseThrow();

        assertThat(target.retry()).isTrue();
        assertThat(ApprovalRetryText.text(target, action("장바구니 담기", "add_cart", "{\"item\":\"우유 2개\"}"), JSON))
            .isEqualTo("실행하지 못한 \"장바구니 담기\"(우유 2개)을 다시 해 줘");
        assertThat(ApprovalRetryText.text(target, null, JSON)).isEqualTo("실행하지 못한 \"장바구니 담기\"을 다시 해 줘");
        ApprovalRetryTarget hidden = ApprovalRetryText.find(view(approval("글 올리기", "hidden_args")), A1).orElseThrow();
        assertThat(ApprovalRetryText.text(hidden, action("글 올리기", "post", "{}"), JSON)).isEqualTo("실행하지 못한 \"글 올리기\"을 다시 해 줘 가려지는 내용 없이");
    }


    @Test
    @DisplayName("맡긴 일 안의 실패는 일이 열려 있으면 그 하위 작업을 다시 해 달라고, 끝났으면 같은 에이전트에게 다시 맡겨 달라고 보낸다")
    void taskText() {
        WorkTreeStep subtask = new WorkTreeStep(WorkTreeStepKindView.SUBTASK, "상품 담기", null, "SUCCEEDED", null, SHOPPING, C1, "not_executable", true, null,
            false);
        WorkTreeItem open = task("이사 준비", subtask, false);
        ConnectorActionView cart = action("장바구니 담기", "add_cart", null);

        assertThat(ApprovalRetryText.text(ApprovalRetryText.find(view(open), C1).orElseThrow(), cart, JSON))
            .isEqualTo("\"이사 준비\" 의 \"상품 담기\" 을 다시 해 줘. \"장바구니 담기\" 을 실행하지 못했어");
        assertThat(ApprovalRetryText.text(ApprovalRetryText.find(view(task("이사 준비", subtask, true)), C1).orElseThrow(), cart, JSON))
            .isEqualTo("쇼핑 담당에게 \"상품 담기\" 을 다시 맡겨 줘. \"장바구니 담기\" 을 실행하지 못했어");
        // 이름 없는 일은 맡긴 에이전트의 카드 머리 글을 쓰고, 지운 에이전트면 그 이름을 쓴다
        WorkTreeStep approvalStep = new WorkTreeStep(WorkTreeStepKindView.APPROVAL, "메일 보내기", null, "REJECTED", null, null, C1, "not_executable", true,
            null, false);
        assertThat(ApprovalRetryText.text(ApprovalRetryText.find(view(task(null, approvalStep, false)), C1).orElseThrow(), null, JSON))
            .isEqualTo("\"지운 에이전트에게 맡긴 일\" 의 \"지운 에이전트에게 맡긴 일\" 을 다시 해 줘. \"메일 보내기\" 을 실행하지 못했어");
    }


    @Test
    @DisplayName("하위 작업이 도는 실패는 서버의 retry 가 거짓 그대로 대상이 되고, 모르는 번호는 찾지 못한다")
    void findsTarget() {
        WorkTreeStep running = new WorkTreeStep(WorkTreeStepKindView.SUBTASK, "비교", null, "RUNNING", null, SHOPPING, C1, "not_executable", false, null,
            false);

        assertThat(ApprovalRetryText.find(view(task("이사 준비", running, false)), C1).orElseThrow().retry()).isFalse();
        assertThat(ApprovalRetryText.find(view(approval("장바구니 담기", "not_executable")), UUID.randomUUID())).isEmpty();
    }


    @Test
    @DisplayName("승인 제목은 선언한 이름이 없으면 원래 도구 이름이고, 대상은 비지 않은 값 가운데 첫 짧은 값이며 짧은 값이 없으면 첫 값을 2칸 들여쓴 JSON 으로 쓴다")
    void titleAndTarget() {
        assertThat(ApprovalRetryText.displayTitle(ConnectorActionView.UNNAMED_TITLE, " upload ")).isEqualTo("upload");
        assertThat(ApprovalRetryText.displayTitle(" ", null)).isEqualTo(ConnectorActionView.UNNAMED_TITLE);
        assertThat(ApprovalRetryText.argTarget("{\"memo\":\"긴\\n글\",\"empty\":\"\",\"to\":\"a@example.com\"}", JSON)).isEqualTo("a@example.com");
        assertThat(ApprovalRetryText.argTarget("{\"count\":2.0,\"to\":\"a@example.com\"}", JSON)).isEqualTo("2");
        assertThat(ApprovalRetryText.argTarget("{\"b\":\"둘\",\"2\":\"번호 키\"}", JSON)).isEqualTo("번호 키");
        assertThat(ApprovalRetryText.argTarget("{\"items\":[1,{\"a\":true}],\"none\":[]}", JSON))
            .isEqualTo("[\n  1,\n  {\n    \"a\": true\n  }\n]");
        assertThat(ApprovalRetryText.argTarget("[1]", JSON)).isNull();
        assertThat(ApprovalRetryText.argTarget("{\"x\":null}", JSON)).isNull();
        assertThat(ApprovalRetryText.argTarget("깨진 글", JSON)).isNull();
    }


    @Test
    @DisplayName("숫자 대상은 브라우저와 같게 쓴다. 큰 정수는 double 로 바꾼 값이고, 1e21 이상이나 1e-6 미만은 지수로 쓴다")
    void numberLikeBrowser() {
        assertThat(ApprovalRetryText.argTarget("{\"n\":1e21}", JSON)).isEqualTo("1e+21");
        assertThat(ApprovalRetryText.argTarget("{\"n\":1000000000000000000000}", JSON)).isEqualTo("1e+21");
        assertThat(ApprovalRetryText.argTarget("{\"n\":12345678901234567890}", JSON)).isEqualTo("12345678901234567000");
        assertThat(ApprovalRetryText.argTarget("{\"n\":-2.50}", JSON)).isEqualTo("-2.5");
        assertThat(ApprovalRetryText.argTarget("{\"n\":0.000001}", JSON)).isEqualTo("0.000001");
        assertThat(ApprovalRetryText.argTarget("{\"n\":1.5e-7}", JSON)).isEqualTo("1.5e-7");
        assertThat(ApprovalRetryText.argTarget("{\"n\":-1.25e30}", JSON)).isEqualTo("-1.25e+30");
    }


    private static WorkTreeView view(WorkTreeItem item) {
        return new WorkTreeView(List.of(item), List.of());
    }


    private static WorkTreeItem approval(String label, String refusal) {
        return new WorkTreeItem("approval:" + A1, WorkTreeKindView.APPROVAL, WorkTreeColumnView.WAITING, label, null, Instant.EPOCH,
            new WorkTreeNow(WorkTreeWaitView.APPROVAL, null, label, null, null, null, null, refusal, true, null), List.of(), null, false, false, List.of(), null);
    }


    private static WorkTreeItem task(String title, WorkTreeStep step, boolean ended) {
        return new WorkTreeItem("work:7", WorkTreeKindView.TASK, WorkTreeColumnView.WAITING, title, null, Instant.EPOCH,
            new WorkTreeNow(WorkTreeWaitView.APPROVAL, null, null, null, null, null, null, step.refusal(), step.retry(), null), List.of(step), null, false, ended,
            List.of(), null);
    }


    private static ConnectorActionView action(String title, String toolName, String argsJson) {
        return new ConnectorActionView(A1, "shop", toolName, title, ToolRisk.WRITE, ActionStatus.REJECTED, argsJson, null, "not_executable",
            Instant.EPOCH, Instant.EPOCH, false, false, Map.of(), false, null, null);
    }
}
