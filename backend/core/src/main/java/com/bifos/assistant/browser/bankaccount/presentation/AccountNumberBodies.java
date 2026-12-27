package com.bifos.assistant.browser.bankaccount.presentation;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/** 번호가 든 요청과 응답을 바이트로만 다룬다. 번호를 글로 만들지 않고, 쓴 바이트는 지운다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AccountNumberBodies {

    /** 본문의 바이트 상한이다. 다섯 칸의 상한과 JSON 의 이스케이프를 담는다. */
    private static final int MAX_BODY = 4 * 1024;


    public static BankAccountInput read(byte[] body) {
        if (body == null || body.length == 0 || body.length > MAX_BODY) {
            throw BankAccountInput.invalid();
        }
        try {
            return BankAccountInput.read(body);
        } finally {
            Arrays.fill(body, (byte)0);
        }
    }


    public static void write(byte[] number, HttpServletResponse response) throws IOException {
        try {
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            OutputStream out = response.getOutputStream();
            out.write("{\"number\":\"".getBytes(StandardCharsets.UTF_8));
            out.write(number);
            out.write("\"}".getBytes(StandardCharsets.UTF_8));
        } finally {
            Arrays.fill(number, (byte)0);
        }
    }
}
