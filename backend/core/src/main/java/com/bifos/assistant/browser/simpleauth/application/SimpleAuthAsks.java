package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState.Step;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityCarrier;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityGender;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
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
            boolean choosable = value.isEmpty() || (isGender(field) ? IdentityGender.fromName(value.get()).isPresent()
                : !field.select() || field.options().contains(value.get()));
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


    /** 사용자가 대화에서 말한 앱의 화면 이름이다. 말하지 않았거나 화면의 앱 목록에 없으면 비어 있고, 저장한 앱도 없으면 카드가 묻는다. */
    static Optional<String> said(SimpleAuthPlan plan) {
        return Optional.ofNullable(plan.chosen()).map(SimpleAuthPlan.Target::label).filter(name -> plan.app(name).isPresent());
    }


    /** 누를 인증 앱의 화면 이름이다. 카드가 고른 번호, 사용자가 대화에서 말한 앱, 저장해 둔 앱 이름의 차례로 본다. */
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
        Optional<String> said = said(plan);
        if (said.isPresent()) {
            return said;
        }
        return merged == null ? Optional.empty()
            : merged.get(SimpleAuthValues.APP).map(bytes -> new String(bytes, StandardCharsets.UTF_8)).filter(name -> plan.app(name).isPresent());
    }


    /** 값을 받는 카드다. {@code missing} 이 null 이면 화면이 묻는 칸을 모두, 아니면 그 칸만 보인다. */
    static SimpleAuthCardState form(String site, SimpleAuthPlan plan, Set<String> missing, boolean apps, boolean saved, boolean saving, String notice) {
        List<SimpleAuthCardState.App> shownApps = new ArrayList<>();
        for (int i = 0; apps && i < plan.apps().size(); i++) {
            shownApps.add(new SimpleAuthCardState.App(APP_ID + i, plan.apps().get(i).label()));
        }
        List<SimpleAuthCardState.Field> fields = plan.fields().stream().filter(field -> missing == null || missing.contains(field.kind()))
            .map(SimpleAuthAsks::shown)
            .toList();
        return new SimpleAuthCardState(site, LoginSites.name(site), Step.FORM, shownApps, fields, null, saved, saving, notice, null);
    }


    /** 통신사를 저장하는 기준은 {@link IdentityValues#merged} 와 같다. */
    private static SimpleAuthCardState.Field shown(SimpleAuthPlan.Field field) {
        if (isGender(field)) {
            List<String> options = Arrays.stream(IdentityGender.values()).map(Enum::name).toList();
            return new SimpleAuthCardState.Field(field.kind(), "성별", false, options, true, List.of());
        }
        boolean secret = SimpleAuthValues.SECRET.equals(field.kind());
        boolean carrier = IdentityKind.CARRIER.field().equals(field.kind());
        boolean saving = !secret && (!carrier || IdentityCarrier.complete(IdentityCarrier.offeredBy(field.options())));
        List<String> once = carrier ? field.options().stream().filter(option -> IdentityCarrier.of(option).isEmpty()).toList() : List.of();
        return new SimpleAuthCardState.Field(field.kind(), field.target().label(), secret, field.options(), saving, once);
    }


    private static boolean isGender(SimpleAuthPlan.Field field) {
        return SimpleAuthValues.GENDER.equals(field.kind());
    }
}
