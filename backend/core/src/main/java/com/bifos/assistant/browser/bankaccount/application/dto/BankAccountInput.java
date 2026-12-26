package com.bifos.assistant.browser.bankaccount.application.dto;

import com.bifos.assistant.browser.bankaccount.domain.AccountJson;
import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

/**
 * 사용자가 넣은 계좌의 칸이다. 온 칸만 있고 나머지는 null 이다. 번호는 숫자만 남긴 바이트다. {@link #toString()} 은 값을 내지 않고, 다 쓴 쪽이
 * {@link #wipe()} 로 지운다.
 */
public record BankAccountInput(AccountOwner owner, String holder, String bank, String nickname, byte[] number) {


    /** 이름표 한 칸의 글자 상한이다. 암호문이 칸에 들어가도록 UTF-16 단위로 센다. */
    public static final int MAX_LABEL = 20;
    /** 15자리와 16자리인 카드 번호가 들어오지 않게 한다. */
    private static final int MAX_DIGITS = 14;
    private static final int MIN_DIGITS = 7;
    private static final Set<String> FIELDS = Set.of("owner", "holder", "bank", "nickname", "number");

    /**
     * API 본문을 읽는다.
     *
     * @throws ApiException 모양이 틀리면 {@code VALIDATION_FAILED}. 메시지에 본문 조각을 넣지 않는다
     */
    public static BankAccountInput read(byte[] body) {
        Map<String, byte[]> fields = Map.of();
        try {
            fields = AccountJson.read(body, FIELDS);
            byte[] owner = fields.get("owner");
            return new BankAccountInput(owner == null ? null : AccountOwner.valueOf(new String(owner, StandardCharsets.UTF_8)),
                label(fields.get("holder"), true), label(fields.get("bank"), false), label(fields.get("nickname"), false), digits(fields.get("number")));
        } catch (IllegalArgumentException ex) {
            throw invalid();
        } finally {
            AccountJson.wipe(fields);
        }
    }


    /** 새 계좌에 꼭 있어야 하는 칸이 모두 왔는가. 예금주만 비울 수 있다. */
    public boolean complete() {
        return owner != null && bank != null && nickname != null && number != null;
    }


    public boolean isEmpty() {
        return owner == null && holder == null && bank == null && nickname == null && number == null;
    }


    public void wipe() {
        if (number != null) {
            Arrays.fill(number, (byte)0);
        }
    }


    public static ApiException invalid() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "계좌 정보를 확인해 주세요. 이름은 20자까지, 번호는 숫자 7자리부터 14자리까지 적을 수 있어요.");
    }


    private static String label(byte[] value, boolean mayBeBlank) {
        if (value == null) {
            return null;
        }
        String text = Normalizer.normalize(new String(value, StandardCharsets.UTF_8).strip(), Normalizer.Form.NFC);
        // 제어 문자는 JSON 에서 여섯 글자로 늘어 암호문의 크기 계산을 깬다
        if (text.length() > MAX_LABEL || text.isEmpty() && !mayBeBlank || text.chars().anyMatch(Character::isISOControl)) {
            throw invalid();
        }
        return text;
    }


    /** 붙임표와 빈칸만 뺀다. 다른 글자가 섞이면 틀린 번호를 저장하지 않도록 거절한다. */
    private static byte[] digits(byte[] value) {
        if (value == null) {
            return null;
        }
        byte[] kept = new byte[value.length];
        int count = 0;
        boolean clean = true;
        for (byte each : value) {
            if (each >= '0' && each <= '9') {
                kept[count++] = each;
            } else {
                clean &= each == '-' || each == ' ';
            }
        }
        try {
            if (!clean || count < MIN_DIGITS || count > MAX_DIGITS) {
                throw invalid();
            }
            return Arrays.copyOf(kept, count);
        } finally {
            Arrays.fill(kept, (byte)0);
        }
    }


    @Override
    public String toString() {
        return "BankAccountInput[값 숨김]";
    }
}
