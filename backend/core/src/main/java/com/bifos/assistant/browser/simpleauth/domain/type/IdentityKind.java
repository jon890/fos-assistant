package com.bifos.assistant.browser.simpleauth.domain.type;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * 사람마다 한 벌로 저장하는 본인 정보의 칸이다. 주민등록번호 뒷자리는 저장하지 않으므로 여기 없다(chat-service-connection 스펙 DECISION87).
 */
public enum IdentityKind {
    NAME,
    BIRTH,
    GENDER,
    GENDER_DIGIT,
    PHONE,
    CARRIER,
    APP;


    /** 카드 본문과 저장하는 JSON 의 칸 이름이다. */
    public String field() {
        return name().toLowerCase(Locale.ROOT);
    }


    /** 그 칸 이름들에 있는 종류다. 저장하지 않는 칸은 빠진다. */
    public static List<IdentityKind> of(Collection<String> fields) {
        return Arrays.stream(values()).filter(kind -> fields.contains(kind.field())).toList();
    }
}
