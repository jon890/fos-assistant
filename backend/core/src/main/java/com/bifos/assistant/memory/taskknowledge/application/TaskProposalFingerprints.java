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

/** 제안 중복과 제안자 집계는 서로 다른 서버 비밀값을 쓴다. 비밀값을 바꾸면 이미 저장한 지문과 대조할 수 없다. */
@Component
@RequiredArgsConstructor
class TaskProposalFingerprints {
    private static final String ALGORITHM = "HmacSHA256";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final ServerSecrets secrets;


    String proposer(Long userId) {
        return hmac(key("task_knowledge_proposer"), userId.toString());
    }


    /** @param blockedVersion 막힘 제안이면 막힌 파일의 버전이다. 막힘은 까닭의 글이 달라도 같은 버전의 같은 절이면 하나로 묶는다. 아니면 null 이다 */
    String proposal(TaskProposal target, String content, String blockedVersion) {
        String subject = target.site() + "\n" + target.section() + "\n";
        if (blockedVersion != null) {
            return hmac(key("task_knowledge_proposal"), "blocked\n" + blockedVersion + "\n" + subject);
        }
        return hmac(key("task_knowledge_proposal"), "edit\n" + subject + normalized(content));
    }


    /** 막힌 까닭의 지문이다. 닫은 줄에는 원문이 없으므로 같은 까닭인지를 이 값으로 견준다. */
    String blockReason(String reason) {
        return hmac(key("task_knowledge_proposal"), "reason\n" + normalized(reason));
    }


    private static String normalized(String content) {
        return Normalizer.normalize(content, Normalizer.Form.NFKC).strip().replaceAll("(?U)\\s+", " ");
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
