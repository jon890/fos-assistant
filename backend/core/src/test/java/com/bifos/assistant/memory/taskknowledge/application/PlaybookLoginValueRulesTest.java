package com.bifos.assistant.memory.taskknowledge.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("작업 지식의 로그인 값 저장 표시")
class PlaybookLoginValueRulesTest {

    private final ServicePlaybooks playbooks = mock(ServicePlaybooks.class);
    private final PlaybookLoginValueRules rules = new PlaybookLoginValueRules(playbooks);


    private static PlaybookSite site(String key, String domain, String extra) {
        Map<String, String> files = new LinkedHashMap<>();
        for (String path : PlaybookFormat.FILES) {
            String name = path.substring(path.lastIndexOf('/') + 1).replace(".md", "").toLowerCase();
            files.put(path, "## 절 {#" + name + "}\n본문\n");
        }
        files.computeIfPresent(PlaybookFormat.MAIN, (path, body) -> "---\nsite: " + key + "\ntitle: 예시\ndomains: [" + domain + "]\n" + extra + "---\n" + body);
        return new PlaybookSite(PlaybookFormat.parse(key, files), Map.of());
    }


    @Test
    @DisplayName("표시가 있는 작업 지식의 등록 도메인만 걸리고, 하위 호스트로 적은 도메인도 등록 도메인으로 본다")
    void matchesMarkedDomains() {
        when(playbooks.sites()).thenReturn(List.of(site("example-bank-com", "www.example-bank.com", "login_values: never\n"),
            site("example-shop-com", "example-shop.com", "")));

        assertThat(rules.never("example-bank.com")).isTrue();
        assertThat(rules.never("login.example-bank.com")).isTrue();
        assertThat(rules.never("example-shop.com")).isFalse();
        assertThat(rules.never("other.com")).isFalse();
    }


    @Test
    @DisplayName("표시의 값은 never 만 받는다")
    void acceptsOnlyNever() {
        assertThatThrownBy(() -> site("example-bank-com", "example-bank.com", "login_values: allowed\n")).isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("절을 바꿔 만든 작업 지식도 표시를 지킨다")
    void keepsMarkWithSections() {
        assertThat(site("example-bank-com", "example-bank.com", "login_values: never\n").playbook().withSections(List.of()).loginValuesNever()).isTrue();
    }
}
