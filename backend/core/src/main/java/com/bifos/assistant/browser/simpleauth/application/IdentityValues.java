package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.bankaccount.domain.AccountJson;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityCarrier;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityGender;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityKind;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 본인 정보 한 벌의 모양이다. 사이트마다 다르게 받는 생년월일 자릿수, 휴대폰 번호의 붙임표, 통신사 이름을 저장할 때 한 모양으로 맞추고, 넣을 때 그 화면의 모양으로
 * 바꾼다. 이름, 생년월일, 휴대폰 번호는 글로 만들지 않고 바이트로만 다룬다. 돌려준 값은 받은 쪽이 지운다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class IdentityValues {

    /** 연도 네 자리까지 적은 생년월일의 길이다. */
    private static final int LONG_BIRTH = 8;
    /** 연도 두 자리만 적은 생년월일의 길이다. */
    private static final int SHORT_BIRTH = 6;
    private static final Set<String> FIELDS = Arrays.stream(IdentityKind.values()).map(IdentityKind::field).collect(Collectors.toUnmodifiableSet());


    /**
     * 프로필의 고치는 본문과 저장한 JSON 에서 칸을 바이트로 꺼낸다. 저장하는 칸만 받는다. 카드 본문은 받는 칸이 달라 {@link SimpleAuthValues#read} 가 읽는다.
     *
     * @throws ApiException 모르는 칸, 글이 아닌 값, 같은 칸 두 번, 상한을 넘는 값이면 {@code VALIDATION_FAILED}. 메시지에 본문 조각을 넣지 않는다
     */
    static SimpleAuthValues read(byte[] json) {
        Map<String, byte[]> fields;
        try {
            fields = AccountJson.read(json, FIELDS);
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
        if (fields.values().stream().anyMatch(value -> value.length > SimpleAuthValues.MAX_VALUE_BYTES)) {
            AccountJson.wipe(fields);
            throw invalid();
        }
        return new SimpleAuthValues(fields);
    }


    private static ApiException invalid() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "identity body is invalid");
    }


    /** 카드로 받은 값에서 저장할 것만 고른 새 값이다. 주민등록번호 뒷자리와, 다른 사이트에 다시 쓸 수 없는 모양의 칸은 뺀다. */
    static SimpleAuthValues storable(SimpleAuthValues given) {
        Map<String, byte[]> kept = new LinkedHashMap<>();
        for (IdentityKind kind : IdentityKind.values()) {
            normalized(kind, given).ifPresent(value -> kept.put(kind.field(), value));
        }
        return new SimpleAuthValues(kept);
    }


    /**
     * 사용자가 프로필에서 고친 값이다. 온 칸이 모두 맞을 때만 저장할 모양의 새 값을 준다. 생년월일은 여덟 자리만 받는다.
     *
     * @throws ApiException 칸이 없거나, 저장하지 않는 칸이 있거나, 모양이 다르면 {@code VALIDATION_FAILED}. 메시지에 값을 넣지 않는다
     */
    static SimpleAuthValues edited(SimpleAuthValues given) {
        SimpleAuthValues kept = storable(given);
        boolean longBirth = kept.get(IdentityKind.BIRTH.field()).map(value -> value.length == LONG_BIRTH).orElse(true);
        if (given.size() == 0 || kept.size() != given.size() || !longBirth) {
            kept.wipe();
            throw invalid();
        }
        return kept;
    }


    /** 저장한 값을 이 화면이 받는 모양으로 바꾼 새 값이다. 저장한 값으로 그 모양을 만들 수 없는 칸은 빼서 카드가 묻게 한다. */
    static SimpleAuthValues fitted(SimpleAuthPlan plan, SimpleAuthValues saved) {
        Map<String, byte[]> values = new LinkedHashMap<>();
        for (SimpleAuthPlan.Field field : plan.fields()) {
            fitted(field, saved).ifPresent(value -> values.put(field.kind(), value));
        }
        saved.get(SimpleAuthValues.APP).ifPresent(app -> values.put(SimpleAuthValues.APP, app.clone()));
        return new SimpleAuthValues(values);
    }


    /** 통신사를 글자로 적는 칸이면 무엇을 적을지 몰라 빈 값이다. 생년월일은 여섯 자리로 여덟 자리를 만들지 않는다. */
    private static Optional<byte[]> fitted(SimpleAuthPlan.Field field, SimpleAuthValues saved) {
        Optional<byte[]> value = saved.get(field.kind());
        if (field.kind().equals(IdentityKind.CARRIER.field())) {
            return value.flatMap(IdentityValues::carrier).flatMap(carrier -> carrier.optionIn(field.options())).map(IdentityValues::bytes);
        }
        if (field.kind().equals(IdentityKind.BIRTH.field()) && field.digits() != null) {
            return value.filter(found -> found.length >= field.digits()).map(found -> Arrays.copyOfRange(found, found.length - field.digits(), found.length));
        }
        return value.map(byte[]::clone);
    }


    /**
     * 있던 한 벌에 새 값을 더한 새 값이다. 새로 받은 칸이 이긴다. 여섯 자리로 받은 생년월일이 있던 여덟 자리와 같은 날이면 여덟 자리를 남기고, 통신사는 화면에서
     * 통신사와 알뜰폰을 모두 고를 수 있을 때만 바꾸고, 아니면 그때만 쓴 것이라 있던 것을 남긴다(chat-service-connection 스펙 REQ17).
     *
     * @param offered 새 값을 받은 화면의 통신사. 사용자가 프로필에서 고쳤으면 모든 통신사다
     * @param newer 새 값을 받은 뒤 사용자가 직접 고친 칸. 있던 것을 남긴다
     */
    static SimpleAuthValues merged(SimpleAuthValues before, SimpleAuthValues added, Set<IdentityCarrier> offered, Set<String> newer) {
        Map<String, byte[]> kept = new LinkedHashMap<>();
        for (IdentityKind kind : IdentityKind.values()) {
            Optional<byte[]> old = before.get(kind.field());
            Optional<byte[]> fresh = added.get(kind.field());
            boolean keepOld = fresh.isEmpty() || newer.contains(kind.field()) || switch (kind) {
                case BIRTH -> old.isPresent() && sameDay(old.get(), fresh.get());
                case CARRIER -> !IdentityCarrier.complete(offered);
                case NAME, GENDER, GENDER_DIGIT, PHONE, APP -> false;
            };
            (keepOld ? old : fresh).ifPresent(value -> kept.put(kind.field(), value.clone()));
        }
        return new SimpleAuthValues(kept);
    }


    /** 더한 뒤에도 새로 받은 것과 다른 통신사가 남았는가. 통신사를 모두 고를 수 없는 화면에서 받은 통신사는 저장하지 않는다. */
    static boolean keptCarrier(SimpleAuthValues merged, SimpleAuthValues added) {
        String field = IdentityKind.CARRIER.field();
        return added.get(field).flatMap(given -> merged.get(field).map(kept -> !Arrays.equals(kept, given))).orElse(false);
    }


    /** 두 한 벌의 칸과 값이 모두 같은가. */
    static boolean same(SimpleAuthValues one, SimpleAuthValues other) {
        return one.fields().equals(other.fields()) && one.fields().stream().allMatch(field -> Arrays.equals(one.get(field).orElseThrow(), other.get(field).orElseThrow()));
    }


    private static boolean sameDay(byte[] old, byte[] fresh) {
        return old.length == LONG_BIRTH && fresh.length == SHORT_BIRTH && Arrays.equals(old, LONG_BIRTH - SHORT_BIRTH, LONG_BIRTH, fresh, 0, SHORT_BIRTH);
    }


    /** 저장할 모양으로 바꾼 새 값이다. 다시 읽을 때의 상한을 넘는 이름과 앱은 한 벌 전체를 못 읽게 하므로 뺀다. */
    private static Optional<byte[]> normalized(IdentityKind kind, SimpleAuthValues given) {
        Optional<byte[]> value = given.get(kind.field());
        return switch (kind) {
            case NAME, APP -> value.filter(IdentityValues::written).filter(found -> found.length <= SimpleAuthValues.MAX_VALUE_BYTES).map(byte[]::clone);
            case BIRTH -> digits(value, IdentityValues::birthday);
            case GENDER -> value.flatMap(found -> IdentityGender.fromName(new String(found, StandardCharsets.UTF_8))).map(gender -> bytes(gender.name()));
            case GENDER_DIGIT -> digits(value, found -> found.length == 1);
            case PHONE -> digits(value, found -> (found.length == 10 || found.length == 11) && found[0] == '0' && found[1] == '1');
            case CARRIER -> value.flatMap(found -> IdentityCarrier.of(new String(found, StandardCharsets.UTF_8))).map(carrier -> bytes(carrier.name()));
        };
    }


    private static Optional<IdentityCarrier> carrier(byte[] name) {
        return IdentityCarrier.fromName(new String(name, StandardCharsets.UTF_8));
    }


    /** 숫자만 남긴 새 값이다. 모양이 다르면 지우고 빈 값을 준다. */
    private static Optional<byte[]> digits(Optional<byte[]> value, Predicate<byte[]> fits) {
        if (value.isEmpty()) {
            return Optional.empty();
        }
        byte[] kept = new byte[value.get().length];
        int count = 0;
        for (byte each : value.get()) {
            if (each >= '0' && each <= '9') {
                kept[count++] = each;
            }
        }
        byte[] found = Arrays.copyOf(kept, count);
        Arrays.fill(kept, (byte)0);
        if (fits.test(found)) {
            return Optional.of(found);
        }
        Arrays.fill(found, (byte)0);
        return Optional.empty();
    }


    /** 있을 수 있는 날짜인가. 여섯 자리는 어느 세기인지 몰라 2월 29일이 있는 해로 본다. */
    private static boolean birthday(byte[] digits) {
        if (digits.length != LONG_BIRTH && digits.length != SHORT_BIRTH) {
            return false;
        }
        int year = digits.length == LONG_BIRTH ? number(digits, 0, 4) : 2000;
        try {
            LocalDate.of(year, number(digits, digits.length - 4, 2), number(digits, digits.length - 2, 2));
            return year >= 1900;
        } catch (DateTimeException ex) {
            return false;
        }
    }


    private static int number(byte[] digits, int from, int count) {
        int number = 0;
        for (int i = from; i < from + count; i++) {
            number = number * 10 + digits[i] - '0';
        }
        return number;
    }


    /** 빈칸만 있는 글이 아닌가. */
    private static boolean written(byte[] value) {
        for (byte each : value) {
            if (each != ' ') {
                return true;
            }
        }
        return false;
    }


    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
