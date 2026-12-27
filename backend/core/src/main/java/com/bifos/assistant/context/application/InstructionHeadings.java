package com.bifos.assistant.context.application;

import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 지침 조립이 넣는 절의 제목 줄과 측정에 적는 절 이름의 표다. 보낸 지침의 절별 글자 수를 셀 때 쓴다.
 *
 * <p>공통 지침 절은 열쇠 이름을 그대로 쓴다. 절을 더하거나 제목을 바꾸면 그 글의 상수에서 제목을 읽으므로 이 표도 함께 바뀐다.
 */
@Component
public class InstructionHeadings {

    /** 제목 줄에서 절 이름으로의 표다. */
    public Map<String, String> keysByHeading() {
        Map<String, String> keys = new LinkedHashMap<>();
        InstructionSections.all().forEach(section -> keys.put(headingOf(InstructionSections.render(section, "")), section.key().name()));
        keys.put(headingOf(UserProfileInstructions.HEADER), "USER_PROFILE");
        keys.put(headingOf(ContextAssembler.AREAS_HEADER), "MEMORY_AREAS");
        keys.put(headingOf(ContextAssembler.GROUP_HEADER), "GROUP_MEMORY");
        keys.put(headingOf(ContextAssembler.USER_HEADER), "USER_MEMORY");
        keys.put(headingOf(ContextAssembler.FACTS_HEADER), "MEMORY_SUMMARY");
        keys.put(headingOf(ContextAssembler.INDEX_HEADER), "MEMORY_INDEX");
        keys.put(InstructionCatalog.PLAN_PREVIEW.heading(), "PLAN_PREVIEW");
        keys.put(headingOf(UnattendedInstructions.SECTION), "UNATTENDED");
        keys.put(headingOf(AssistantNameInstructions.HEADER), "ASSISTANT_NAME");
        return keys;
    }


    /** 절 글의 첫 줄이다. */
    public static String headingOf(String section) {
        return section.lines().findFirst().orElseThrow();
    }
}
