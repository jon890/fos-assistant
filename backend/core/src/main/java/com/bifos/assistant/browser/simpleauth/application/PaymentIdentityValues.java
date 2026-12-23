package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntPredicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 결제 창에 넣을 휴대폰 번호와 생년월일의 모양을 본다. 값을 글로 만들지 않고 숫자 바이트만 남긴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PaymentIdentityValues {

    private static final int BIRTH = 8;


    /** 카드에서 받은 값이다. 휴대폰 번호와 생년월일 8자리가 모두 맞을 때만 숫자만 남긴 새 값을 준다. */
    static Optional<SimpleAuthValues> checked(SimpleAuthValues given) {
        return of(given, false, true, true);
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
            byte[] full = digits(saved, "birth");
            picked.put("birth", shortBirth && full.length == BIRTH ? Arrays.copyOfRange(full, 2, BIRTH) : full);
            if (shortBirth && full.length == BIRTH) {
                Arrays.fill(full, (byte)0);
            }
        }
        SimpleAuthValues values = new SimpleAuthValues(picked);
        boolean phoneFits = !phone || fits(picked.get("phone"), length -> length == 10 || length == 11) && picked.get("phone")[0] == '0' && picked.get("phone")[1] == '1';
        boolean birthFits = !birth || fits(picked.get("birth"), length -> length == (shortBirth ? BIRTH - 2 : BIRTH));
        if (phoneFits && birthFits) {
            return Optional.of(values);
        }
        values.wipe();
        return Optional.empty();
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
