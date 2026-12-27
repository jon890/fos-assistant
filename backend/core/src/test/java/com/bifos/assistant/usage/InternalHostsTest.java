package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.usage.execution.domain.InternalHosts;
import com.bifos.assistant.usage.execution.domain.ToolDetailPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 작업 과정 줄의 사이트 이름과 답이 읽은 원문 주소가 내부 호스트를 같은 기준으로 거르는지 본다. */
class InternalHostsTest {

    @ParameterizedTest
    @DisplayName("밖에서 열 수 없는 호스트는 작업 과정 줄에도 읽은 원문 주소에도 보이지 않는다")
    @ValueSource(
        strings = {
            "localhost", "router", "app.localhost", "printer.local", "db.internal", "10.0.0.1", "203.0.113.7", "999.1.1.1", "127.1", "1.2.3.4.5",
            "[::1]", "[fd00::1.2.3.4]"
        })
    void internalHostIsHiddenInBothLists(String host) {
        assertThat(InternalHosts.contains(host)).isTrue();
        for (String address : new String[] {"https://" + host + "/a", "https://" + host.toUpperCase() + ":8443/a", "http://" + host + "./a"}) {
            assertThat(ToolDetailPolicy.shown("web_extract", address, false)).as(address).isNull();
            assertThat(SourceReadSummaries.readKey(address)).as(address).isNull();
        }
    }


    @ParameterizedTest
    @DisplayName("밖에서 열 수 있는 호스트는 내부 이름과 비슷해도 두 곳에 모두 보인다")
    @ValueSource(strings = {"example.com", "local.example.com", "internal.example.com", "mylocal.com", "localhost.example.com", "1.example.com"})
    void publicHostIsShownInBothLists(String host) {
        assertThat(InternalHosts.contains(host)).isFalse();
        assertThat(ToolDetailPolicy.shown("web_extract", "https://" + host + "/a?q=1", false)).isEqualTo(host);
        assertThat(SourceReadSummaries.readKey("https://" + host + "/a?q=1")).isEqualTo("https://" + host + "/a");
    }
}
