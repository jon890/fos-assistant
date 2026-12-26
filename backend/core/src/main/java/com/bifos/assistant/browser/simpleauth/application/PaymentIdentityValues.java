package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntPredicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 결제 창에 넣을 휴대폰 번호와 생년월일의 모양을 본다. 간편인증 화면에 넣을 생년월일의 자릿수도 여기서 바꾼다. 값을 글로 만들지 않고 숫자 바이트만 남긴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PaymentIdentityValues {

    private static final int BIRTH = 8;


    /** 카드에서 받은 값이다. 휴대폰 번호와 생년월일 8자리가 모두 저장할 수 있는 값일 때만 숫자만 남긴 새 값을 준다. 없는 날짜는 저장할 때 빠지므로 여기서 거절한다. */
    static Optional<SimpleAuthValues> checked(SimpleAuthValues given) {
        SimpleAuthValues storable = IdentityValues.storable(given);
        try {
            return of(storable, false, true, true);
        } finally {
            storable.wipe();
        }
    }


    /**
     * 저장한 값에서 화면이 묻는 칸만 고른 새 값이다. 하나라도 없거나 모양이 다르면 빈 값이다.
     *
     * @param shortBirth 화면이 생년월일을 여섯 자리로 묻는가
     */
    static Optional<SimpleAuthValues> of(SimpleAuthValues saved, boolean shortBirth, boolean phone, boolean birth) {
        Map<String, byte[]> picked = new LinkedHashMap<>();
        if (phone) {
            picked.put("phone", digits(saved, "phone"));
        }
        if (birth) {
            picked.put("birth", birth(saved, shortBirth ? BIRTH - 2 : BIRTH).orElseGet(() -> new byte[0]));
        }
        SimpleAuthValues values = new SimpleAuthValues(picked);
        boolean phoneFits = !phone || fits(picked.get("phone"), length -> length == 10 || length == 11) && picked.get("phone")[0] == '0' && picked.get("phone")[1] == '1';
        boolean birthFits = !birth || picked.get("birth").length > 0;
        if (phoneFits && birthFits) {
            return Optional.of(values);
        }
        values.wipe();
        return Optional.empty();
    }


    /** 저장한 생년월일을 화면이 묻는 자릿수로 바꾼 숫자다. 여덟 자리를 여섯 자리로 물으면 앞 두 자리를 뺀다. 여섯 자리로는 여덟 자리를 만들지 못해 빈 값이다. */
    static Optional<byte[]> birth(SimpleAuthValues saved, int length) {
        byte[] full = digits(saved, "birth");
        if (full.length == length) {
            return Optional.of(full);
        }
        Optional<byte[]> cut = full.length == BIRTH && length == BIRTH - 2 ? Optional.of(Arrays.copyOfRange(full, 2, BIRTH)) : Optional.empty();
        Arrays.fill(full, (byte)0);
        return cut;
    }


    private static boolean fits(byte[] value, IntPredicate length) {
        return length.test(value.length);
    }


    /** 숫자만 남긴다. 붙임표나 빈칸을 넣은 값도 받는다. */
    private static byte[] digits(SimpleAuthValues values, String field) {
        byte[] raw = values.get(field).orElseGet(() -> new byte[0]);
        byte[] kept = new byte[raw.length];
        int count = 0;
        for (byte each : raw) {
            if (each >= '0' && each <= '9') {
                kept[count++] = each;
            }
        }
        byte[] result = Arrays.copyOf(kept, count);
        Arrays.fill(kept, (byte)0);
        return result;
    }
}
