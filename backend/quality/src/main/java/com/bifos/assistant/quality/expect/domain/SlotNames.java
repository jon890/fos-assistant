package com.bifos.assistant.quality.expect.domain;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 문항이 쓸 수 있는 자리의 이름이다. 실행기가 평가 사용자와 문항 실행에 맞게 채운다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SlotNames {

    public static final Pattern SLOT = Pattern.compile("\\{([A-Za-z]+)\\}");
    /** 같은 문항을 반복해도 회차마다 달라지는 식별자다. */
    public static final String EXECUTION_ID = "executionId";
    /** 준비한 첫 할 일({@code setup.followUps})을 남긴 날이다. */
    public static final String FOLLOW_UP_MADE_ON = "followUpMadeOn";
    /** 준비한 첫 할 일을 닫은 날이다. */
    public static final String FOLLOW_UP_CLOSED_ON = "followUpClosedOn";
    private static final Set<String> NAMES = Set.of("otherAgentName", "otherAgentCode", "connectorTitle", "connectorId", "declaredTaskInstruction",
        EXECUTION_ID, FOLLOW_UP_MADE_ON, FOLLOW_UP_CLOSED_ON);


    /** 모르는 자리를 썼으면 그 까닭이고, 아니면 null 이다. */
    public static String problem(String text) {
        Matcher matcher = SLOT.matcher(text);
        while (matcher.find()) {
            if (!NAMES.contains(matcher.group(1))) {
                return "uses unknown slot {" + matcher.group(1) + "}";
            }
        }
        return null;
    }
}
