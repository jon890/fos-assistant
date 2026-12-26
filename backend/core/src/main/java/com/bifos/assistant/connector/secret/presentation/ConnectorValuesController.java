package com.bifos.assistant.connector.secret.presentation;

import com.bifos.assistant.connector.secret.application.ConnectorCredentials;
import com.bifos.assistant.connector.secret.application.dto.CredentialRedeemed;
import com.bifos.assistant.connector.secret.presentation.ConnectorValuesDtos.RedeemedValues;
import com.bifos.assistant.connector.secret.presentation.ConnectorValuesDtos.RefusedValues;
import com.bifos.assistant.connector.secret.presentation.ConnectorValuesDtos.ValuesRequest;
import com.bifos.assistant.connector.secret.presentation.ConnectorValuesDtos.ValuesResponse;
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
    public ResponseEntity<ValuesResponse> values(@RequestBody(required = false) ValuesRequest request) {
        CredentialRedeemed redeemed = request == null
            ? credentials.redeem(null, null, null) : credentials.redeem(request.ticket(), request.connection(), request.connector());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(
            redeemed.rejection() == null ? 200 : redeemed.rejection().status()).cacheControl(CacheControl.noStore());
        if (redeemed.rejection() != null) {
            return response.body(new RefusedValues(redeemed.rejection().word()));
        }
        return response.body(new RedeemedValues(redeemed.values(), redeemed.oauthTokenUrl()));
    }
}
