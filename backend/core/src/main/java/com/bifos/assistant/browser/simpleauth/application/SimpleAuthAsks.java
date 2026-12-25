package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState.Step;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 간편인증 카드가 무엇을 물을지 정한다. 받은 값과 저장값으로 채우지 못한 칸과 앱을 고르고, 값을 받는 카드를 만든다. 값은 응답에 넣지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class SimpleAuthAsks {

    private static final String APP_ID = "a";


    /** 카드에도 저장에도 값이 없어 다시 물을 칸이다. 저장한 값이 지금 화면의 선택지에 없거나 앞자리와 나머지로 나눠 넣지 못하는 번호면 그 칸도 다시 묻는다. */
    static Set<String> missing(SimpleAuthPlan plan, SimpleAuthValues given, SimpleAuthValues merged) {
        Set<String> missing = new LinkedHashSet<>();
        for (SimpleAuthPlan.Field field : plan.fields()) {
            Optional<String> value = merged.get(field.kind()).map(bytes -> new String(bytes, StandardCharsets.UTF_8));
            boolean choosable = !field.select() || value.isEmpty() || field.options().contains(value.get());
            boolean phone = !SimpleAuthPlan.PHONE.equals(field.kind()) || value.isEmpty() || plan.takesPhone(value.get().replaceAll("\\D", ""));
            if (!choosable || !phone) {
                if (given.get(field.kind()).isPresent()) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "a value does not fit the field on this screen");
                }
                value = Optional.empty();
            }
            if (value.isEmpty()) {
                missing.add(field.kind());
            }
        }
        return missing;
    }


    /** 판단에 보낼 화면 글에서 가릴 본인 정보다. 사이트가 바꿔 적는 모양도 담는다. 앱과 통신사 이름, 한 자리 숫자는 화면의 다른 글까지 가리므로 뺀다. */
    static List<String> held(SimpleAuthValues values) {
        List<String> held = new ArrayList<>();
        if (values == null) {
            return held;
        }
        for (String kind : List.of("name", "birth", "rrn_back", SimpleAuthPlan.PHONE)) {
            values.get(kind).map(bytes -> new String(bytes, StandardCharsets.UTF_8)).ifPresent(held::add);
        }
        values.get("birth").map(SimpleAuthAsks::digits).filter(birth -> birth.length() == 8).ifPresent(birth -> {
            held.add(birth);
            held.add(birth.substring(2));
            for (String mark : List.of("-", ".", "/")) {
                held.add(birth.substring(0, 4) + mark + birth.substring(4, 6) + mark + birth.substring(6));
            }
        });
        values.get(SimpleAuthPlan.PHONE).map(SimpleAuthAsks::digits).filter(phone -> phone.length() == 11).ifPresent(phone -> {
            held.add(phone);
            held.add(phone.substring(3));
            held.add(phone.substring(3, 7) + "-" + phone.substring(7));
            held.add(phone.substring(7));
        });
        return held;
    }


    private static String digits(byte[] value) {
        return new String(value, StandardCharsets.UTF_8).replaceAll("\\D", "");
    }


    /** 누를 인증 앱의 화면 이름이다. 카드가 고른 번호가 먼저이고, 없으면 저장해 둔 앱 이름의 선택지다. */
    static Optional<String> appOf(SimpleAuthPlan plan, SimpleAuthValues given, SimpleAuthValues merged) {
        Optional<String> picked = given.get(SimpleAuthValues.APP).map(bytes -> new String(bytes, StandardCharsets.UTF_8));
        if (picked.isPresent()) {
            for (int i = 0; i < plan.apps().size(); i++) {
                if (picked.get().equals(APP_ID + i)) {
                    return Optional.of(plan.apps().get(i).label());
                }
            }
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the chosen app is not on this card");
        }
        return merged == null ? Optional.empty()
            : merged.get(SimpleAuthValues.APP).map(bytes -> new String(bytes, StandardCharsets.UTF_8)).filter(name -> plan.app(name).isPresent());
    }


    /** 값을 받는 카드다. {@code missing} 이 null 이면 화면이 묻는 칸을 모두, 아니면 그 칸만 보인다. */
    static SimpleAuthCardState form(String site, SimpleAuthPlan plan, Set<String> missing, boolean apps, boolean saved, String notice) {
        List<SimpleAuthCardState.App> shownApps = new ArrayList<>();
        for (int i = 0; apps && i < plan.apps().size(); i++) {
            shownApps.add(new SimpleAuthCardState.App(APP_ID + i, plan.apps().get(i).label()));
        }
        List<SimpleAuthCardState.Field> fields = plan.fields().stream().filter(field -> missing == null || missing.contains(field.kind()))
            .map(field -> new SimpleAuthCardState.Field(field.kind(), field.target().label(), SimpleAuthValues.SECRET.equals(field.kind()), field.options()))
            .toList();
        return new SimpleAuthCardState(site, LoginSites.name(site), Step.FORM, shownApps, fields, null, saved, notice, null);
    }
}
