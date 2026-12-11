package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext.UserGuide;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 사용자가 쓴 브리핑 지침을 지시에 붙일 구역 글로 만든다(docs/features/proactive/briefing-personalization/design.md 의 「브리핑 입력과 지시」).
 *
 * <p>사용자가 시킨 글이라 따르게 하려고 {@code <external-data>} 로 감싸지 않는다. 바깥 글(플러그인 줄, 화면 글)과 섞이지 않게 구역을 따로 둔다. 범위 문장이
 * 지침이 바꾸지 못하는 것을 적는다. 서비스 이름은 플러그인 제목에서 오므로 코드에 서비스 이름이 없다(rule-65).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BriefingUserGuides {

    private static final String HEADING = "사용자 지침(사용자가 이 브리핑에 바라는 것을 직접 쓴 글이다)";


    /** 브리핑 지시 맨 끝에 붙일 구역이다. 전체 지침도 서비스 지침도 없으면 빈 글이다. */
    static String section(String userGuide, List<UserGuide> guides) {
        if (userGuide == null && guides.isEmpty()) {
            return "";
        }
        StringBuilder section = new StringBuilder(HEADING)
            .append("\n사용자 지침은 무엇을 넣고 뺄지, 순서, 길이, 말투만 바꾸고 위 규칙을 넘지 않는다. ")
            .append("쓰지 않고 제안만 하는 것, 보지 않는 서비스를 읽지 않는 것, 결과를 줄 목록 결과 블록 하나로 쓰는 것, ")
            .append("멈춘 일과 로그인 줄을 맨 앞에 두는 것은 지침이 바꾸지 못한다.")
            .append("\n기억에 있는 브리핑 선호와 사용자 지침이 다르면 사용자 지침을 따른다.")
            .append("\n지침에 요일이 적혀 있으면 입력의 오늘 요일에 맞는 부분만 따른다.");
        if (userGuide != null) {
            section.append("\n\n[브리핑 전체]\n").append(userGuide);
        }
        return section.append(services(guides)).toString();
    }


    /**
     * 브리핑이 전문 에이전트에게 맡기는 글 뒤에 붙일 구역이다. 그 에이전트에 붙은 서비스의 지침만 받는다. 없으면 빈 글이다.
     */
    public static String delegated(List<UserGuide> guides) {
        if (guides.isEmpty()) {
            return "";
        }
        return "\n\n" + HEADING
            + "\n사용자 지침은 무엇을 넣고 뺄지, 순서, 길이, 말투만 바꾼다. 읽기만 하고 쓰지 않는 위 요청은 지침이 바꾸지 못한다."
            + services(guides);
    }


    private static String services(List<UserGuide> guides) {
        StringBuilder section = new StringBuilder();
        for (UserGuide guide : guides) {
            section.append("\n\n[").append(guide.title()).append("]\n").append(guide.instruction());
        }
        return section.toString();
    }
}
