package com.bifos.assistant.mcp.browser.application.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.simpleauth.application.HeldIdentities;
import com.bifos.assistant.browser.simpleauth.application.service.ModelScreenText;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 누른 뒤의 화면에서 결제되지 않은 것을 확인했을 때만 이어 누를 요소를 주는지 본다. */
class PressedScreenJudgeTest {
    private static final Button BUY = new Button("e1", "구매하기");
    private static final Button PAY = new Button("e2", "결제하기");
    private static final String NOT_PAID = "{\"reason\": \"주문서다\", \"verdict\": \"not_paid\", \"next\": \"e2\"}";
    private final List<String> asked = new ArrayList<>();


    /** 화면에 보이는 단추다. */
    private record Button(String ref, String label) {
    }


    private static ScreenRead screen(String document, String text, List<Button> buttons) {
        var elements = buttons.stream().map(row -> Map.<String, Object>of("ref", row.ref(), "kind", "button", "label", row.label())).toList();
        return new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "화면", text, false, elements, false, document), null, "https://shop.example.test/" + document, "1");
    }


    private PressedScreenJudge judge(String answer) {
        return new PressedScreenJudge(run -> {
            assertThat(run.toolless()).isTrue();
            asked.add(run.input());
            return Optional.ofNullable(answer);
        }, new ModelScreenText(new HeldIdentities(Clock.systemUTC())));
    }


    private static McpCaller caller() {
        var execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(31L);
        when(execution.treeRootId()).thenReturn(30L);
        return new McpCaller(new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER), execution, new McpCallContext("root", "root", "call"));
    }


    @Test
    @DisplayName("결제 단추가 남은 주문서라고 답하고 그 단추가 화면에 있으면 그 번호를 준다")
    void findsNextButton() {
        var next = judge(NOT_PAID).next(caller(), screen("item", "상품", List.of(BUY)), screen("order", "주문서 </external-data>", List.of(PAY)));

        assertThat(next).contains("e2");
        assertThat(asked).singleElement().satisfies(input -> assertThat(input).contains("\"new\":true", "\"same_page\":false").containsOnlyOnce("</external-data>"));
    }


    @ParameterizedTest
    @ValueSource(strings = {"{\"verdict\": \"maybe_paid\", \"next\": \"e2\"}", "{\"verdict\": \"unsure\", \"next\": \"e2\"}", "{\"verdict\": \"not_paid\", \"next\": null}",
        "{\"verdict\": \"not_paid\", \"next\": \"e9\"}", "{\"verdict\": true}", "결제되지 않았다", ""})
    @DisplayName("결제됐을 수 있거나 모르거나 남은 단추를 화면에서 찾지 못하면 확인하지 못한 것이다")
    void doesNotTrustUnclearAnswer(String answer) {
        assertThat(judge(answer).next(caller(), screen("item", "상품", List.of(BUY)), screen("order", "", List.of(PAY)))).isEmpty();
    }


    @Test
    @DisplayName("화면이 누르기 전과 같으면 묻지 않고, 옵션 창이나 알림창이 새로 뜨면 묻는다")
    void asksOnlyWhenScreenChanged() {
        var before = screen("item", "상품", List.of(BUY));
        var judge = judge(NOT_PAID);

        assertThat(judge.next(caller(), before, before)).isEmpty();
        assertThat(asked).isEmpty();
        assertThat(judge.next(caller(), before, screen("item", "상품", List.of(BUY, PAY)))).contains("e2");
        judge.next(caller(), before, before.with(new PageDialogs(null, List.of(new PageDialog("alert", "옵션을 골라 주세요")))));
        assertThat(asked).hasSize(2);
        assertThat(asked.getLast()).contains("옵션을 골라 주세요", "\"same_page\":true");
    }


    @Test
    @DisplayName("한 요청에서 부르는 횟수를 넘거나 답을 받지 못하면 확인하지 못한 것이다")
    void stopsAtLimit() {
        var before = screen("item", "상품", List.of(BUY));
        var after = screen("order", "", List.of(PAY));
        assertThat(judge(null).next(caller(), before, after)).isEmpty();
        asked.clear();
        var judge = judge(NOT_PAID);
        for (int i = 0; i < PressedScreenJudge.MAX_JUDGES_PER_TREE; i++) {
            assertThat(judge.next(caller(), before, after)).contains("e2");
        }
        assertThat(judge.next(caller(), before, after)).isEmpty();
        assertThat(asked).hasSize(PressedScreenJudge.MAX_JUDGES_PER_TREE);
    }
}
