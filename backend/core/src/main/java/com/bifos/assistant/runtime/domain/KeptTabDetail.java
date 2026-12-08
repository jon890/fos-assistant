package com.bifos.assistant.runtime.domain;

import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * {@code browser_tab_keep} 줄의 {@code detail} 모양이다(docs/features/browser/browser-lock/design.md 의 「비서 일의 탭」, 설계 DECISION12). 답 아래 「열어
 * 둔 탭」 카드가 그 탭을 열도록 실행 기록에 탭 번호와 사이트 이름만 남긴다. 탭 번호는 Chrome 이 매긴 뜻 없는 값이라 사용자 정보가 아니다.
 *
 * <p>새 컬럼 없이 {@code 탭 번호 + 공백 + 사이트} 로 적는다. 브라우저 도구의 {@code detail} 은 서버만 적으므로 다른 모양이 섞이지 않는다. CDP 탭 번호에는 공백이
 * 없다. 읽는 곳은 이 클래스만 거친다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class KeptTabDetail {

    public static final String TOOL = "browser_tab_keep";


    public static String format(String tabId, String site) {
        return tabId + " " + site;
    }


    /** 남긴 탭 줄이면 그 탭 번호다. */
    public static Optional<String> tabId(String toolName, String detail) {
        int space = kept(toolName, detail) ? detail.indexOf(' ') : -1;
        return space > 0 ? Optional.of(detail.substring(0, space)) : Optional.empty();
    }


    /** 사람에게 보일 글이다. 남긴 탭 줄이면 탭 번호를 뺀 사이트이고, 그 밖에는 그대로다. */
    public static String shown(String toolName, String detail) {
        int space = kept(toolName, detail) ? detail.indexOf(' ') : -1;
        return space > 0 ? detail.substring(space + 1) : detail;
    }


    private static boolean kept(String toolName, String detail) {
        return detail != null && toolName != null && (toolName.equals(TOOL) || toolName.endsWith("__" + TOOL));
    }
}
