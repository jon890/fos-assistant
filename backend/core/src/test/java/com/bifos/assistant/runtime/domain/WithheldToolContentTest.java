package com.bifos.assistant.runtime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 실행 기록에서 내용을 가리는 도구의 범위를 확인한다. 이름은 목록에서 꺼내지 않고 글자로 적어, 목록에서 하나가 빠지면 실패한다. */
class WithheldToolContentTest {

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "browser_page_read", "browser_page_open", "browser_page_act", "browser_page_screenshot", "browser_page_click", "service_connect",
        "browser_turn_wait", "browser_login_needed", "browser_simple_auth_request", "browser_file_save", "browser_file_upload",
        "browser_tabs", "browser_tab_open", "browser_tab_close"})
    @DisplayName("브라우저 도구는 지금 이름과 지난 기록에만 남은 옛 이름 모두 내용과 오류 글을 가린다")
    void withholdsEveryBrowserTool(String name) {
        for (String recorded : new String[] {name, "mcp__fos_assistant__" + name}) {
            assertThat(WithheldToolContent.browser(recorded)).as(recorded).isTrue();
            assertThat(WithheldToolContent.withholdsErrorText(recorded)).as(recorded).isTrue();
        }
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"product_page_read", "my_browser_tabs", "browser_tabs_more", "mcp__fos_assistant__browser_page"})
    @DisplayName("이름의 일부만 같은 도구는 브라우저 도구로 보지 않는다")
    void keepsOtherTools(String name) {
        assertThat(WithheldToolContent.browser(name)).isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"task_suggestion_check", "mcp__fos_assistant__task_suggestion_check"})
    @DisplayName("비서 제안 초안 검사는 제안의 글이 실린 인자와 오류 글을 가린다")
    void withholdsSuggestionDraft(String name) {
        assertThat(WithheldToolContent.remembers(name)).isTrue();
        assertThat(WithheldToolContent.withholdsErrorText(name)).isTrue();
        assertThat(ToolDetailRedactor.redactFailedArguments("{\"cards\":[{\"title\":\"합성제안제목\"}]}", name)).doesNotContain("합성제안제목");
        assertThat(WithheldToolContent.remembers("my_task_suggestion_check")).isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"file_space_send", "mcp__fos_assistant__file_space_send"})
    @DisplayName("내 파일을 메일로 보내는 도구는 파일 이름과 주소가 실린 내용과 오류 글을 가린다")
    void withholdsFileSend(String name) {
        assertThat(WithheldToolContent.remembers(name)).isTrue();
        assertThat(WithheldToolContent.withholdsErrorText(name)).isTrue();
    }
}
