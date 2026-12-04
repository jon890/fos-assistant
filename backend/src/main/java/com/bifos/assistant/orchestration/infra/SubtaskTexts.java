package com.bifos.assistant.orchestration.infra;

import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 하위 작업의 이름과 지시를 저장할 때 암호화하고 읽을 때 푼다(ADR-20261008 / data-encryption).
 *
 * <p>AAD 는 {@code delegated_subtask:<줄 번호>:<칸>:user:<주인>} 이다. 줄을 저장해 번호가 생긴 뒤 암호화한다. 암호화가 꺼져 있으면 평문으로 둔다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SubtaskTexts {

    /** 암호문을 풀지 못했을 때 보이는 글이다. */
    public static final String UNREADABLE = "읽을 수 없는 메시지입니다.";

    private final TextCipher cipher;


    /** 저장한 줄의 평문 이름과 지시를 암호문으로 바꾼다. 같은 트랜잭션 안에서 부른다. */
    public void seal(DelegatedSubtask subtask) {
        if (!cipher.enabled()) {
            return;
        }
        SealedText name = sealOne(subtask, "name", subtask.nameText());
        SealedText task = sealOne(subtask, "task", subtask.taskText());
        subtask.sealTexts(name.content(), task.content(), name.keyId());
    }


    public String name(DelegatedSubtask subtask) {
        return open(subtask, "name", subtask.nameText());
    }


    public String task(DelegatedSubtask subtask) {
        return open(subtask, "task", subtask.taskText());
    }


    private SealedText sealOne(DelegatedSubtask subtask, String column, String plain) {
        return cipher.seal(subtask.userId(), aad(subtask, column), plain)
            .orElseThrow(() -> new IllegalStateException("subtask text encryption is not enabled"));
    }


    private String open(DelegatedSubtask subtask, String column, String stored) {
        if (subtask.textKeyId() == null) {
            return stored;
        }
        Optional<String> opened = cipher.open(subtask.textKeyId(), subtask.userId(), aad(subtask, column), stored);
        return opened.orElseGet(() -> {
            log.warn("하위 작업 글을 풀지 못했다 subtaskId={} column={}", subtask.id(), column);
            return UNREADABLE;
        });
    }


    private static String aad(DelegatedSubtask subtask, String column) {
        return "delegated_subtask:" + subtask.id() + ":" + column + ":user:" + subtask.userId();
    }
}
