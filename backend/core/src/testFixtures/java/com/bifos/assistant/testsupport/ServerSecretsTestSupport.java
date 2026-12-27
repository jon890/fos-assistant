package com.bifos.assistant.testsupport;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import com.bifos.assistant.crypto.infra.DatabaseServerSecrets;
import com.bifos.assistant.crypto.infra.repository.ServerSecretRepository;
import com.bifos.assistant.notification.infra.GeneratedVapidKeys;
import com.bifos.assistant.notification.infra.VapidKeys;
import java.util.Map;
import org.springframework.context.ApplicationContext;

/**
 * 컨텍스트와 H2 메모리 DB 를 함께 쓰는 검사 사이에 서버 비밀값이 남지 않게 한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ServerSecretsTestSupport {

    /** 모든 줄을 지우고 캐시를 비운다. 저장소가 없는 작은 컨텍스트에서는 아무것도 하지 않는다 */
    public static void reset(ApplicationContext context) {
        context.getBeanProvider(ServerSecretRepository.class).ifAvailable(ServerSecretRepository::deleteAllInBatch);
        context.getBeanProvider(DatabaseServerSecrets.class).ifAvailable(DatabaseServerSecrets::invalidateAll);
    }


    /** 검사 전용 VAPID 키를 저장소에 넣는다. 저장소가 없는 작은 컨텍스트에서는 아무것도 하지 않는다 */
    static void seed(ApplicationContext context) {
        // 웹 푸시는 서버 비밀값 vapid 로만 켜진다. 검사마다 새 검사 전용 키 쌍을 넣는다. 키가 꺼진 동작은 VapidKeys spy 로 본다.
        context.getBeanProvider(DatabaseServerSecrets.class).ifAvailable(secrets -> {
            if (secrets.available()) {
                GeneratedVapidKeys generated = VapidKeys.generate("mailto:test@example.invalid");
                secrets.write(VapidKeys.SECRET_NAME, generated.sealed(),
                    Map.of("publicKey", generated.publicKey(), "subject", "mailto:test@example.invalid"), null);
            }
        });
    }
}
