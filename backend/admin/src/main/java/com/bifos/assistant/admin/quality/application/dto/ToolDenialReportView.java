package com.bifos.assistant.admin.quality.application.dto;

import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import java.util.List;

/**
 * 관리자 품질 화면의 "서버가 막은 플러그인 도구" 와 "서버가 막은 화면 도구" 다. 모든 그룹을 합친 값이고 사용자, 그룹, 대화, 사이트, 도구 인자, 메시지는
 * 없다.
 *
 * @param days 센 날 수
 * @param total 기간 안에 거절한 플러그인 도구 호출 수
 * @param reasons 플러그인 도구를 거절한 까닭. 많은 것부터이고 거절이 없는 까닭은 들지 않는다
 * @param browser 거절한 화면 도구 호출
 */
public record ToolDenialReportView(int days, long total, List<Reason> reasons, Browser browser) {

    /**
     * 까닭 하나의 값이다.
     *
     * @param tools 그 까닭으로 거절한 도구. 많은 것부터다
     */
    public record Reason(ActionDenyReason reason, long count, List<Tool> tools) {
    }

    /**
     * 도구 하나의 값이다.
     *
     * @param connector 플러그인 id
     * @param title 플러그인 선언의 제목. 읽지 못하면 id
     * @param tool 원래 도구 이름. 확인하지 못한 호출은 Hermes 등록 이름
     */
    public record Tool(String connector, String title, String tool, long count) {
    }

    /**
     * 화면 도구의 값이다.
     *
     * @param total 기간 안에 거절한 화면 도구 호출 수
     * @param reasons 거절한 까닭. 많은 것부터다
     */
    public record Browser(long total, List<BrowserReason> reasons) {
    }

    /**
     * 화면 도구를 거절한 까닭 하나의 값이다.
     *
     * @param reason 거절한 까닭의 정해 둔 코드
     * @param tools 그 까닭으로 거절한 화면 도구. 많은 것부터다
     */
    public record BrowserReason(String reason, long count, List<BrowserTool> tools) {
    }

    /**
     * 화면 도구 하나의 값이다.
     *
     * @param tool 원래 도구 이름
     */
    public record BrowserTool(String tool, long count) {
    }
}
