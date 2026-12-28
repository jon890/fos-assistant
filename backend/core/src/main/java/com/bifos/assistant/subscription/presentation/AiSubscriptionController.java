package com.bifos.assistant.subscription.presentation;

import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.subscription.application.service.ProviderCredentialService;
import com.bifos.assistant.subscription.application.service.SubscriptionLoginService;
import com.bifos.assistant.subscription.application.dto.AiSubscription;
import com.bifos.assistant.subscription.presentation.AiSubscriptionDtos.SaveTokenRequest;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로그인한 사용자 자신의 개인 구독 연결을 다루는 설정 「AI 구독」 경로다(Claude 구독 스펙 REQ2). 요청 본문이 사용자를 정하지 못한다.
 */
@RestController
@RequestMapping("/api/v1/ai-subscriptions")
@RequiredArgsConstructor
public class AiSubscriptionController {

    private final CurrentUserProvider currentUser;
    private final ProviderCredentialService credentials;
    private final SubscriptionLoginService logins;


    @GetMapping
    public List<AiSubscription> list() {
        return credentials.list(currentUser.require());
    }


    @PutMapping("/{provider}")
    public AiSubscription save(@PathVariable String provider, @RequestBody SaveTokenRequest request) {
        return credentials.save(currentUser.require(), provider, request == null ? null : request.value());
    }


    @DeleteMapping("/{provider}")
    public ResponseEntity<Void> remove(@PathVariable String provider) {
        credentials.remove(currentUser.require(), provider);
        return ResponseEntity.noContent().build();
    }


    @PostMapping("/{provider}/login")
    public AiSubscription startLogin(@PathVariable String provider) {
        return logins.start(currentUser.require(), provider);
    }


    @DeleteMapping("/{provider}/login")
    public ResponseEntity<Void> cancelLogin(@PathVariable String provider) {
        logins.cancel(currentUser.require(), provider);
        return ResponseEntity.noContent().build();
    }
}
