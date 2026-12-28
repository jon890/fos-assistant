package com.bifos.assistant.proactive.check.memoryjob.application.service;

import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.memory.userprofile.application.UserProfileSeeding;
import com.bifos.assistant.memory.userprofile.application.dto.SeedBatch;
import com.bifos.assistant.proactive.check.application.dto.SuggestReceipt;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 프로필 처음 나누기와 다시 나누기 실행(계기 {@code PROFILE_SEED})의 입력을 만들고 결과를 넘긴다(docs/features/memory/user-profile/design.md 의 「처음
 * 나누기(PR2)」 1단계). 검사와 적기는 {@link UserProfileSeeding} 이 한다.
 *
 * <p>실행기가 고른 묶음은 그 실행이 끝날 때까지 실행 줄 번호로 들고 있다. 결과를 적을 때 그 묶음에 든 기억만 받는다. 서버가 다시 뜨면 묶음이 사라지고 그 실행은 기동
 * 정리가 닫아 실패로 남는다. 다음 차례가 같은 묶음을 다시 고른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProfileSeedTurns {

    private final UserProfileSeeding seeding;
    private final Map<Long, SeedBatch> batches = new ConcurrentHashMap<>();


    /** 그 실행 줄의 묶음을 둔다. 실행 줄과 같은 트랜잭션에서 부른다. */
    public void prepare(Long checkId, SeedBatch batch) {
        batches.put(checkId, batch);
    }


    /** 도는 실행이 없을 때 실행기가 부른다. 결과를 받지 못하고 끝난 실행의 묶음을 비운다. */
    public void forgetAll() {
        batches.clear();
    }


    /** 그 실행의 입력이다. 기억마다 번호, revision, 볼 칸, 제목, 요약, 본문이고 기억 글은 {@code <external-data>} 로 감싼다(rule-55). */
    String input(ProactiveCheck check, InstructionSet set) {
        SeedBatch batch = batches.get(check.id());
        if (batch == null) {
            return set.part(InstructionCatalog.PROFILE_SEED, "opening") + "\n\n기억\n없음";
        }
        String memories = batch.entries().stream()
            .map(entry -> "- 번호 " + entry.memoryId() + ", revision " + entry.revision() + ", 볼 칸 " + String.join(", ", entry.fields())
                + "\n  제목: " + entry.title() + "\n  요약: " + (entry.summary().isBlank() ? "없음" : entry.summary()) + "\n  본문:\n"
                + entry.content())
            .collect(Collectors.joining("\n\n"));
        return set.part(InstructionCatalog.PROFILE_SEED, batch.resplit() ? "resplit-opening" : "opening") + "\n\n기억\n" + ExternalData.wrap(memories);
    }


    /**
     * 마지막 답의 결과 블록을 적는다. 블록을 읽지 못하면 {@code INVALID_RESULT} 이고 다음 시도가 같은 묶음을 다시 본다. 적었으면 {@code NOTHING_NEW} 다. 답과
     * 보고는 남기지 않는다.
     */
    SuggestReceipt receive(ProactiveCheck check, String output) {
        SeedBatch batch = batches.remove(check.id());
        if (batch == null) {
            log.warn("처음 나누기 묶음을 찾지 못했다 checkId={}", check.id());
            return new SuggestReceipt(CheckOutcome.INVALID_RESULT, CheckInvalidReason.NO_BLOCK);
        }
        String invalid = seeding.receive(batch, output);
        if (invalid != null) {
            log.warn("처음 나누기 결과 블록을 읽지 못했다 checkId={} reason={} answerLength={}", check.id(), invalid,
                output == null ? 0 : output.length());
            return new SuggestReceipt(CheckOutcome.INVALID_RESULT, CheckInvalidReason.valueOf(invalid));
        }
        return new SuggestReceipt(CheckOutcome.NOTHING_NEW, null);
    }
}
