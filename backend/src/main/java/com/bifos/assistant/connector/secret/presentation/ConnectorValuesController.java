package com.bifos.assistant.connector.secret.presentation;

import com.bifos.assistant.connector.secret.application.ConnectorCredentials;
import com.bifos.assistant.connector.secret.application.dto.CredentialRedeemed;
import com.bifos.assistant.connector.secret.presentation.ConnectorValuesDtos.ValuesRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 실행기가 도구 호출의 값 표식으로 연결 값을 받는 경로다(docs/features/platform/user-secret-store/design.md 의 「값 받기 경로」).
 *
 * <p>JWT 없이 받고 본문의 표식이 권한이다. 거절은 까닭 낱말 하나만 답한다. 응답은 캐시하지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class ConnectorValuesController {
    private final ConnectorCredentials credentials;


    @PostMapping("/internal/connector-values")
    public ResponseEntity<Map<String, Object>> values(@RequestBody(required = false) ValuesRequest request) {
        CredentialRedeemed redeemed = request == null
            ? credentials.redeem(null, null, null) : credentials.redeem(request.ticket(), request.connection(), request.connector());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(
            redeemed.rejection() == null ? 200 : redeemed.rejection().status()).cacheControl(CacheControl.noStore());
        if (redeemed.rejection() != null) {
            return response.body(Map.of("error", redeemed.rejection().word()));
        }
        // 통로 주소는 단추 연결이 아니면 null 로 둔다. 실행기가 그 칸을 읽는다.
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("values", redeemed.values());
        body.put("oauth_token_url", redeemed.oauthTokenUrl());
        return response.body(body);
    }
}
