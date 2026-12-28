package com.bifos.assistant.task.infra;

import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskContentOpener;
import com.bifos.assistant.task.domain.WriteTarget;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 예약 작업의 제목과 지시문, 시작 글을 저장할 때 암호화하고 읽을 때 푼다(ADR-20261008 / data-encryption).
 *
 * <p>AAD 는 {@code task:<작업 번호>:title:user:<작업 주인>} , {@code task:<작업 번호>:instruction:user:<작업 주인>},
 * {@code task:<작업 번호>:start_text:user:<작업 주인>} 이다.
 * 데이터베이스에서 암호문을 다른 줄이나 다른 칸으로 옮기거나 주인을 바꾸면 풀리지 않고 {@link Task#UNREADABLE_CONTENT} 가 보인다. 풀지 못한 시작 글은 없는 것으로 본다.
 * 보통 작업의 쓸 곳은 {@code briefing_items} 칸에 {@code {"v": 1, "write_target": {"id", "tab", "title"}}} 로 두고 AAD 의 칸 이름은 {@code write_target} 이다.
 * 작업 줄이 주인을 갖고 있어 따로 읽지 않는다. 점검 작업의 지시문은 없으므로(null) 암호화하지 않는다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class TaskContents implements TaskContentOpener {

    private static final String START_TEXT = "start_text";
    private static final String WRITE_TARGET = "write_target";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final TextCipher cipher;


    /** 새 글을 암호화해 저장하는가. 거짓이면 평문으로 저장한다 */
    public boolean sealing() {
        return cipher.enabled();
    }


    /**
     * 줄 번호가 있는 작업의 제목과 지시문을 암호화해 적는다. 그 칸에 지금 들어 있는 평문이 대상이다.
     *
     * <p>암호화가 꺼져 있으면 아무것도 하지 않는다.
     */
    public void seal(Task task) {
        if (!cipher.enabled()) {
            return;
        }
        Long owner = task.ownerUserId();
        String title = task.title();
        SealedText sealedTitle = cipher.seal(owner, aad(task, "title"), title)
            .orElseThrow(() -> new IllegalStateException("task encryption is not enabled"));
        String instruction = task.instruction();
        SealedText sealedInstruction = instruction == null
            ? null
            : cipher.seal(owner, aad(task, "instruction"), instruction)
                .orElseThrow(() -> new IllegalStateException("task encryption is not enabled"));
        task.sealContent(
            sealedTitle.content(),
            sealedTitle.keyId(),
            sealedInstruction == null ? null : sealedInstruction.content(),
            sealedInstruction == null ? null : sealedInstruction.keyId());
        // 고치지 않은 시작 글은 이미 암호문이다. 풀지 못한 암호문을 다시 적어 잃지 않게 평문일 때만 암호화한다.
        String startText = task.startTextKeyId() == null ? task.startText() : null;
        if (startText != null) {
            SealedText sealedStartText = cipher.seal(owner, aad(task, START_TEXT), startText)
                .orElseThrow(() -> new IllegalStateException("task encryption is not enabled"));
            task.sealStartText(sealedStartText.content(), sealedStartText.keyId());
        }
    }


    /** 방금 적은 암호문이 그 평문으로 풀리는지 본다. 이미 있는 줄을 암호화하는 배치가 옛 글을 잃지 않게 한다. */
    public boolean opensTo(Task task, String title, String instruction, String startText) {
        Optional<String> openedStartText = task.startTextKeyId() == null
            ? Optional.ofNullable(task.storedStartText())
            : cipher.open(task.startTextKeyId(), task.ownerUserId(), aad(task, START_TEXT), task.storedStartText());
        if (!openedStartText.equals(Optional.ofNullable(startText))) {
            return false;
        }
        boolean titleOk = cipher.open(task.titleKeyId(), task.ownerUserId(), aad(task, "title"), task.storedTitle())
            .filter(title::equals)
            .isPresent();
        if (task.instructionKeyId() == null) {
            return titleOk && instruction == null && task.storedInstruction() == null;
        }
        return titleOk
            && cipher.open(task.instructionKeyId(), task.ownerUserId(), aad(task, "instruction"), task.storedInstruction())
                .filter(opened -> opened.equals(instruction))
                .isPresent();
    }


    /**
     * 암호문 제목과 지시문, 시작 글을 풀어 평문과 빈 key 칸으로 되돌린다. 옛 버전으로 내리기 전의 풀기 배치만 쓴다.
     *
     * @return 하나라도 풀지 못하면 거짓이고 줄은 그대로다
     */
    public boolean unseal(Task task) {
        Optional<String> title = cipher.open(task.titleKeyId(), task.ownerUserId(), aad(task, "title"), task.storedTitle());
        if (title.isEmpty()) {
            return false;
        }
        String instruction = task.storedInstruction();
        if (task.instructionKeyId() != null) {
            Optional<String> opened = cipher.open(
                task.instructionKeyId(), task.ownerUserId(), aad(task, "instruction"), task.storedInstruction());
            if (opened.isEmpty()) {
                return false;
            }
            instruction = opened.get();
        }
        String startText = task.storedStartText();
        if (task.startTextKeyId() != null) {
            Optional<String> opened = cipher.open(
                task.startTextKeyId(), task.ownerUserId(), aad(task, START_TEXT), task.storedStartText());
            if (opened.isEmpty()) {
                return false;
            }
            startText = opened.get();
        }
        task.unsealContent(title.get(), instruction, startText);
        return true;
    }


    @Override
    public String openTitle(Task task) {
        return open(task, "title", task.titleKeyId(), task.storedTitle());
    }


    @Override
    public String openInstruction(Task task) {
        return open(task, "instruction", task.instructionKeyId(), task.storedInstruction());
    }


    @Override
    public String openStartText(Task task) {
        Optional<String> opened = cipher.open(
            task.startTextKeyId(), task.ownerUserId(), aad(task, START_TEXT), task.storedStartText());
        if (opened.isEmpty()) {
            log.warn("예약 작업 글을 풀지 못했다 taskId={} field={}", task.id(), START_TEXT);
        }
        return opened.orElse(null);
    }


    @Override
    public WriteTarget openWriteTarget(Task task) {
        Optional<String> opened = task.briefingItemsKeyId() == null
            ? Optional.of(task.briefingItems())
            : cipher.open(task.briefingItemsKeyId(), task.ownerUserId(), aad(task, WRITE_TARGET), task.briefingItems());
        Optional<WriteTarget> target = opened.flatMap(TaskContents::targetOf);
        if (target.isEmpty()) {
            log.warn("예약 작업 글을 풀지 못했다 taskId={} field={}", task.id(), WRITE_TARGET);
        }
        return target.orElse(null);
    }


    /** 줄 번호가 있는 작업의 쓸 곳을 저장할 글로 바꾼다. 암호화가 꺼져 있으면 평문이고 key 가 없다. */
    public SealedText sealWriteTarget(Task task, WriteTarget target) {
        ObjectNode content = JSON.createObjectNode().put("v", 1);
        content.putObject(WRITE_TARGET).put("id", target.id()).put("tab", target.tab()).put("title", target.title()).put("link", target.link());
        String plain = JSON.writeValueAsString(content);
        return cipher.enabled()
            ? cipher.seal(task.ownerUserId(), aad(task, WRITE_TARGET), plain).orElseThrow(() -> new IllegalStateException("task encryption is not enabled"))
            : new SealedText(plain, null);
    }


    private static Optional<WriteTarget> targetOf(String plain) {
        try {
            JsonNode target = JSON.readTree(plain).path(WRITE_TARGET);
            // 링크를 만들지 못한 곳은 JSON null 로 저장된다. asString 은 그것을 빈 글로 읽어 링크가 있는 것처럼 보인다
            JsonNode link = target.path("link");
            return target.path("id").isString() && target.path("tab").isString() && target.path("title").isString()
                ? Optional.of(new WriteTarget(target.path("id").stringValue(), target.path("tab").stringValue(), target.path("title").stringValue(),
                    link.isString() ? link.stringValue() : null))
                : Optional.empty();
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }


    private String open(Task task, String field, Long keyId, String sealed) {
        return cipher.open(keyId, task.ownerUserId(), aad(task, field), sealed)
            .orElseGet(() -> {
                log.warn("예약 작업 글을 풀지 못했다 taskId={} field={}", task.id(), field);
                return Task.UNREADABLE_CONTENT;
            });
    }


    private static String aad(Task task, String field) {
        return "task:" + task.id() + ":" + field + ":user:" + task.ownerUserId();
    }
}
