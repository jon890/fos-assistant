package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.memory.domain.TaskProposal;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 제안 중복과 제안자 집계는 서로 다른 서버 비밀값을 쓴다. */
@Component
@RequiredArgsConstructor
class TaskProposalFingerprints {
    private static final String ALGORITHM = "HmacSHA256";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final ServerSecrets secrets;


    String proposer(Long userId) {
        return hmac(key("task_knowledge_proposer"), userId.toString());
    }


    String proposal(TaskProposal target, String content, String blockedVersion) {
        String subject = target.site() + "\n" + target.section() + "\n";
        String type = blockedVersion == null ? "edit\n" : "blocked\n" + blockedVersion + "\n";
        String normalized = Normalizer.normalize(content, Normalizer.Form.NFKC).strip().replaceAll("(?U)\\s+", " ");
        return hmac(key("task_knowledge_proposal"), type + subject + normalized);
    }


    private synchronized String key(String name) {
        if (!secrets.available()) {
            throw unavailable();
        }
        return secrets.read(name).orElseGet(() -> {
            // 이미 있는 키를 풀 수 없다면 옛 제안과 다른 지문을 만들지 않는다.
            if (secrets.exists(name)) {
                throw unavailable();
            }
            byte[] key = new byte[32];
            RANDOM.nextBytes(key);
            String value = HexFormat.of().formatHex(key);
            secrets.write(name, value, Map.of(), null);
            return value;
        });
    }


    private static String hmac(String key, String input) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(HexFormat.of().parseHex(key), ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw unavailable();
        }
    }


    private static ApiException unavailable() {
        return new ApiException(ErrorCode.SECRET_STORE_UNAVAILABLE, "지금은 공용 제안을 저장할 수 없어요.");
    }
}
