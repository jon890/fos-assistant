package com.bifos.assistant.browser.bankaccount.presentation;

import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountsView;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「내 프로필」 의 저장한 계좌 API 다. 요청자 자신의 계좌만 다룬다. 계약은 {@code contracts/control-plane/platform/bank-account.yaml} 이 갖는다. 번호가 든
 * 본문은 바이트로만 읽고 쓰며 로그와 오류에 넣지 않는다.
 */
@RestController
@RequestMapping("/api/v1/me/accounts")
@RequiredArgsConstructor
public class BankAccountController {

    /** 본문의 바이트 상한이다. 다섯 칸의 상한과 JSON 의 이스케이프를 담는다. */
    private static final int MAX_BODY = 4 * 1024;

    private final BankAccounts accounts;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public BankAccountsView list() {
        return accounts.list(currentUser.require().id());
    }


    @PostMapping
    public BankAccountView add(@RequestBody(required = false) byte[] body) {
        return accounts.add(currentUser.require().id(), read(body));
    }


    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAll() {
        accounts.deleteAll(currentUser.require().id());
    }


    @PatchMapping("/{id}")
    public BankAccountView edit(@PathVariable String id, @RequestBody(required = false) byte[] body) {
        return accounts.edit(currentUser.require().id(), id, read(body));
    }


    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String id) {
        accounts.delete(currentUser.require().id(), id);
    }


    /** 번호 전체를 준다. 번호를 글로 만들지 않으려고 응답에 바이트로 바로 쓰고 지운다. */
    @PostMapping("/{id}/number")
    public void reveal(@PathVariable String id, HttpServletResponse response) throws IOException {
        byte[] number = accounts.reveal(currentUser.require().id(), id);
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


    private static BankAccountInput read(byte[] body) {
        if (body == null || body.length == 0 || body.length > MAX_BODY) {
            throw BankAccountInput.invalid();
        }
        try {
            return BankAccountInput.read(body);
        } finally {
            Arrays.fill(body, (byte)0);
        }
    }
}
