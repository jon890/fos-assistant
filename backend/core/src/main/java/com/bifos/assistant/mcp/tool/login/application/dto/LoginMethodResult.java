package com.bifos.assistant.mcp.tool.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.WayKind;
import java.util.List;

/**
 * 로그인 카드의 방법을 바꾼 결과다.
 *
 * @param status {@code LoginMethodRequests} 의 결과 값
 * @param offered 그 카드에서 고를 수 있는 방법. 모르면 비어 있다
 * @param code 앱에 넣을 코드. 비서가 대화에 적는다. 로그에 남지 않게 {@link #toString} 에서 뺀다. 아직 없으면 null 이다
 */
public record LoginMethodResult(String status, List<WayKind> offered, String code) {

    public LoginMethodResult {
        offered = List.copyOf(offered);
    }


    /** 고를 방법이나 코드가 없는 결과다. */
    public static LoginMethodResult of(String status) {
        return new LoginMethodResult(status, List.of(), null);
    }


    @Override
    public String toString() {
        return "LoginMethodResult[status=" + status + ", offered=" + offered + ", 코드 숨김]";
    }
}
