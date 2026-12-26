package com.bifos.assistant.connector.site.config;

import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 이 서비스의 화면이 뜨는 호스트다. 비서의 브라우저가 이 호스트와 그 아래 호스트를 열거나 읽거나 조작하지 못한다. 비서가 사용자의 화면에서 저장한 것을 사용자가 정한 것으로
 * 읽지 않게 한다(docs/features/proactive/scheduled-write-permission/design.md 의 「사용자가 정한 지시」).
 *
 * @param hosts 값은 운영 설정에서 넣는다. 비면 막을 화면을 모르므로 예약 작업의 시킨 쓰기도 열지 않는다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.own-service")
public record OwnServiceProperties(@NotNull List<String> hosts) {

    /** 자기 화면을 막을 수 있는가. */
    public boolean known() {
        return !names().isEmpty();
    }


    public boolean owns(String url) {
        String host = WebHosts.host(url);
        return !host.isEmpty() && names().stream().anyMatch(own -> LoginSites.belongs(host, own));
    }


    /** 환경 변수로 넣은 빈칸은 호스트가 아니다. */
    public List<String> names() {
        return hosts.stream().map(String::strip).filter(host -> !host.isEmpty()).toList();
    }
}
