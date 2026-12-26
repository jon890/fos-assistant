package com.bifos.assistant.quality.expect.domain;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 문항이 쓸 수 있는 자리의 이름이다. 운영에 따라 달라지는 값이라 실행기가 평가 사용자의 데이터로 채운다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SlotNames {

    public static final Pattern SLOT = Pattern.compile("\\{([A-Za-z]+)\\}");
    private static final Set<String> NAMES = Set.of("otherAgentName", "otherAgentCode", "connectorTitle", "connectorId", "declaredTaskInstruction");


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
