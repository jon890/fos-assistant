package com.bifos.assistant.browser.bankaccount.presentation;

import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountsView;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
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

    private final BankAccounts accounts;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public BankAccountsView list() {
        return accounts.list(currentUser.require().id());
    }


    @PostMapping
    public BankAccountView add(@RequestBody(required = false) byte[] body) {
        return accounts.add(currentUser.require().id(), AccountNumberBodies.read(body));
    }


    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAll() {
        accounts.deleteAll(currentUser.require().id());
    }


    @PatchMapping("/{id}")
    public BankAccountView edit(@PathVariable String id, @RequestBody(required = false) byte[] body) {
        return accounts.edit(currentUser.require().id(), id, AccountNumberBodies.read(body));
    }


    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String id) {
        accounts.delete(currentUser.require().id(), id);
    }


    /** 번호 전체를 준다. */
    @PostMapping("/{id}/number")
    public void reveal(@PathVariable String id, HttpServletResponse response) throws IOException {
        AccountNumberBodies.write(accounts.reveal(currentUser.require().id(), id), response);
    }
}
