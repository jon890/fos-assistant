package com.bifos.assistant.orchestration.subtask.infra;

import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 하위 작업의 이름과 지시를 저장할 때 암호화하고 읽을 때 푼다(ADR-20261008 / data-encryption).
 *
 * <p>AAD 는 {@code delegated_subtask:<줄 번호>:<칸>:user:<주인>} 이다. 줄을 저장해 번호가 생긴 뒤 암호화한다. 암호화가 꺼져 있으면 평문으로 둔다.
 * 일 이름({@code title}), 계획 JSON({@code work_plan_text}), 선택 안내({@code delegation_guidance_text})는 이름, 지시와 같은 key 로, 맡은 에이전트의 보고({@code report})는 따로 감싼다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SubtaskTexts {

    /** 암호문을 풀지 못했을 때 보이는 글이다. */
    public static final String UNREADABLE = "읽을 수 없는 메시지입니다.";
    /** 계획 JSON 칸의 AAD 이름이다. */
    private static final String PLAN = "work_plan_text";
    private static final String GUIDANCE = "delegation_guidance_text";

    private final TextCipher cipher;


    /** 저장한 줄의 평문 이름과 지시를 암호문으로 바꾼다. 같은 트랜잭션 안에서 부른다. */
    public void seal(DelegatedSubtask subtask) {
        if (!cipher.enabled()) {
            return;
        }
        SealedText name = sealOne(subtask, "name", subtask.nameText());
        SealedText task = sealOne(subtask, "task", subtask.taskText());
        String title = subtask.workTitleText() == null ? null : sealOne(subtask, "title", subtask.workTitleText()).content();
        subtask.sealTexts(name.content(), task.content(), title, name.keyId());
        if (subtask.delegationGuidanceText() != null) {
            SealedText guidance = sealOne(subtask, GUIDANCE, subtask.delegationGuidanceText());
            if (!name.keyId().equals(guidance.keyId())) {
                throw new IllegalStateException("subtask guidance key changed");
            }
            subtask.sealGuidance(guidance.content());
        }
        if (subtask.workPlanText() != null) {
            subtask.sealPlan(sealOne(subtask, PLAN, subtask.workPlanText()).content());
        }
    }


    /** 이름과 지시는 그대로 두고 계획 JSON 만 같은 key 로 갱신한다. */
    public void replacePlan(DelegatedSubtask subtask, String json) {
        if (subtask.textKeyId() == null) {
            subtask.sealPlan(json);
            seal(subtask);
            return;
        }
        SealedText sealed = sealOne(subtask, PLAN, json);
        if (!subtask.textKeyId().equals(sealed.keyId())) {
            throw new IllegalStateException("subtask text key changed");
        }
        subtask.sealPlan(sealed.content());
    }


    /** 계획 JSON 평문이다. 계획 없이 만든 일이거나 풀지 못하면 비어 있다(docs/features/agent/plan-preview/design.md 의 「계획 저장」). */
    public Optional<String> plan(DelegatedSubtask subtask) {
        String stored = subtask.workPlanText();
        if (stored == null || subtask.textKeyId() == null) {
            return Optional.ofNullable(stored);
        }
        Optional<String> opened = cipher.open(subtask.textKeyId(), subtask.userId(), aad(subtask, PLAN), stored);
        if (opened.isEmpty()) {
            log.warn("하위 작업 계획을 풀지 못했다 subtaskId={}", subtask.id());
        }
        return opened;
    }


    /** 일 이름이다. 없거나 풀지 못하면 null 이다. 읽지 못한 글을 고치기가 일 이름으로 다시 감싸 굳히지 않게 한다. */
    public String title(DelegatedSubtask subtask) {
        String stored = subtask.workTitleText();
        if (stored == null || subtask.textKeyId() == null) {
            return stored;
        }
        return cipher.open(subtask.textKeyId(), subtask.userId(), aad(subtask, "title"), stored).orElseGet(() -> {
            log.warn("하위 작업 일 이름을 풀지 못했다 subtaskId={}", subtask.id());
            return null;
        });
    }


    /** 보고 JSON 을 감싼다. 암호화가 꺼져 있으면 평문과 빈 key 다. */
    public SealedText sealReport(DelegatedSubtask subtask, String json) {
        return cipher.seal(subtask.userId(), aad(subtask, "report"), json).orElseGet(() -> new SealedText(json, null));
    }


    /** 마지막 보고 JSON 이다. 없거나 풀지 못하면 빈 값이다. */
    public Optional<String> openReport(DelegatedSubtask subtask) {
        String stored = subtask.reportText();
        if (stored == null || subtask.reportKeyId() == null) {
            return Optional.ofNullable(stored);
        }
        Optional<String> opened = cipher.open(subtask.reportKeyId(), subtask.userId(), aad(subtask, "report"), stored);
        if (opened.isEmpty()) {
            log.warn("하위 작업 보고를 풀지 못했다 subtaskId={}", subtask.id());
        }
        return opened;
    }


    public String name(DelegatedSubtask subtask) {
        return open(subtask, "name", subtask.nameText());
    }


    public String task(DelegatedSubtask subtask) {
        return open(subtask, "task", subtask.taskText());
    }


    /** 안내에 멈춤 조건이 있을 수 있으므로 풀지 못한 안내 없이 새 실행을 시작하지 않는다. */
    public DelegationGuidance guidance(DelegatedSubtask subtask) {
        String stored = subtask.delegationGuidanceText();
        if (stored == null) {
            return null;
        }
        if (subtask.textKeyId() == null) {
            return new DelegationGuidance(stored);
        }
        return new DelegationGuidance(cipher.open(subtask.textKeyId(), subtask.userId(), aad(subtask, GUIDANCE), stored)
            .orElseThrow(() -> new IllegalStateException("subtask guidance is unreadable")));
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
