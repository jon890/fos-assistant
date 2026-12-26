package com.bifos.assistant.mcp.application.dto;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthToggle;
import java.time.Instant;
import java.util.List;

/**
 * 간편인증 도구의 답이다.
 *
 * @param reason 원격 화면으로 넘겼을 때의 판정 사유, 또는 적지 않은 고를 칸의 이름표, 또는 사이트가 요청을 받지 않은 까닭, 또는 고르지 않았는데 켜진 동의의 이름표(뒤의 셋은 사이트가 쓴 글)
 * @param previousAt 앞 요청이 갔는지 몰라 보내지 않았거나 원격 화면으로 넘겼을 때만 주는, 앞 요청을 보낸 때
 * @param toggles 비서가 필수 동의를 고를 칸. 동의를 아직 고르지 않았거나, 사이트가 스스로 고른 라디오 때문에 멈췄을 때만 있다
 */
public record SimpleAuthResult(String status, String reason, Instant previousAt, List<SimpleAuthToggle> toggles) {

    public SimpleAuthResult {
        toggles = List.copyOf(toggles);
    }


    public SimpleAuthResult(String status, String reason, Instant previousAt) {
        this(status, reason, previousAt, List.of());
    }


    public SimpleAuthResult(String status) {
        this(status, null, null);
    }


    public SimpleAuthResult(String status, String reason) {
        this(status, reason, null);
    }
}
