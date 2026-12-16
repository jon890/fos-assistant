package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.BrowserRetryService;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpBrowserRetriesTest {
    @Test
    @DisplayName("한 브리핑 서비스의 자리 기다림 상한을 써도 다른 서비스의 재시도는 남는다")
    void exhaustingCapacityDoesNotStopOtherServices() {
        var caller = mock(McpCaller.class);
        when(caller.executionId()).thenReturn(31L);
        var retries = new McpBrowserRetries();

        assertThat(waitForCapacity(retries, caller, "mail")).containsEntry("isError", false);
        Map<String, Object> stopped = waitForCapacity(retries, caller, "mail");
        assertThat(stopped).containsEntry("isError", true);
        assertThat(stopped.toString()).contains("다음 서비스를 읽는다");
        assertThat(retries.serviceStopped(caller, "mail")).contains(stopped);
        assertThat(retries.serviceStopped(caller, "calendar")).isEmpty();
        assertThat(retries.browserStopped(caller)).isEmpty();
        assertThat(waitForCapacity(retries, caller, "calendar")).containsEntry("isError", false);
    }


    private static Map<String, Object> waitForCapacity(McpBrowserRetries retries, McpCaller caller, String serviceId) {
        return retries.retry(caller, "capacity_wait", "capacity", "기동 자리가 없다", "자리를 기다린다", true,
            new BrowserRetryService(serviceId, "다음 서비스를 읽는다"));
    }
}
