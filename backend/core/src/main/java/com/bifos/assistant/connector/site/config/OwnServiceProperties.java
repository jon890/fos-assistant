package com.bifos.assistant.connector.site.config;

import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 이 서비스의 화면이 뜨는 호스트다. 비서의 브라우저가 이 호스트와 그 아래 호스트를 열거나 읽거나 조작하지 못한다. 비서가 사용자의 화면에서 저장한 것을 사용자가 정한 것으로
 * 읽지 않게 한다(docs/features/proactive/scheduled-write-permission/design.md 의 「사용자가 정한 지시」).
 *
 * @param hosts 값은 운영 설정에서 넣는다. 비거나 호스트 이름이 아닌 값이 있으면 막을 화면을 모르므로 예약 작업의 시킨 쓰기도 열지 않는다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.own-service")
public record OwnServiceProperties(@NotNull List<String> hosts) {

    /** 브라우저 서비스는 소문자 호스트와 글자 그대로 견준다. 주소 앞부분, 포트, 경로, 대문자, 끝점이 있으면 어떤 화면과도 맞지 않는다. */
    private static final Pattern HOST = Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*");


    /** 자기 화면을 막을 수 있는가. 값 하나라도 호스트 이름이 아니면 그 화면을 막지 못하므로 거짓이다. */
    public boolean known() {
        return !names().isEmpty() && malformed() == 0;
    }


    /** 호스트 이름이 아닌 값의 수다. */
    public long malformed() {
        return names().stream().filter(name -> !HOST.matcher(name).matches()).count();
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
