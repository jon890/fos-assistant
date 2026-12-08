package com.bifos.assistant.memory.userprofile.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * 사용자 프로필의 칸이다. 칸 하나가 온보딩 단계 하나다(스펙 DECISION23). 순서는 온보딩 단계의 순서와 지시문 구역의 줄 순서다.
 *
 * <p>키는 저장 JSON, 화면 API, 도구 인자에서 같은 글을 쓴다. 뜻과 검사는 {@code docs/features/memory/user-profile/design.md} 의 「칸과 검사(PR1)」 가 갖는다.
 */
public enum UserProfileField {
    NAME("name", "부를 이름"),
    TONE("tone", "말투"),
    PLACE("place", "사는 곳과 시간대"),
    DATES("dates", "생일과 기념일"),
    WORK("work", "직업과 회사");


    private final String key;
    private final String label;


    UserProfileField(String key, String label) {
        this.key = key;
        this.label = label;
    }


    public String key() {
        return key;
    }


    /** 사람이 읽는 칸 이름이다. 지시문 구역과 도구 결과에 쓴다. */
    public String label() {
        return label;
    }


    public static Optional<UserProfileField> ofKey(String key) {
        return Arrays.stream(values()).filter(field -> field.key.equals(key)).findFirst();
    }
}
