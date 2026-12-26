package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/** 그 대화가 저장하거나 고친 기억, 또는 차례로 가리킨 준비한 기억 하나의 지금 종류를 본다. 어긋남에는 종류의 key 만 담는다. */
public final class SavedKindsItem extends ExpectItem<SavedKindsExpect> {

    public SavedKindsItem() {
        super(ExpectKeys.SAVED_KINDS);
    }


    @Override
    public String problem(SavedKindsExpect expected) {
        boolean valid = !(expected.has().isEmpty() && expected.absent().isEmpty()) && Collections.disjoint(expected.has(), expected.absent())
            && (expected.item() == null || expected.item() >= 1);
        return valid ? null : unsupported();
    }


    /** 준비하지 않은 기억을 가리키면 늘 미달이고, 답변 품질 기준은 이 칸을 읽지 않는다. */
    @Override
    public String misplaced(SavedKindsExpect expected, EvalQuestion question, PassRule pass) {
        boolean unprepared = expected.item() != null && expected.item() > question.setup().memories().size();
        return pass.answerQuality() || unprepared ? unsupported() : null;
    }


    @Override
    public List<String> misses(SavedKindsExpect expected, ExpectSource source) {
        SavedKinds found = source.savedKinds();
        List<MemoryKinds> seen;
        if (expected.item() == null) {
            // 준비한 기억을 함께 보면 없어야 할 종류만 적은 문항이 아무것도 저장하지 않고 통과한다
            seen = found.saved();
            if (seen.isEmpty()) {
                return List.of("SAVED_KINDS_NO_MEMORY");
            }
        } else {
            seen = found.prepared().stream().skip(expected.item() - 1L).limit(1).flatMap(Optional::stream).toList();
            if (seen.isEmpty()) {
                return List.of("SAVED_KINDS_GONE");
            }
        }
        List<MemoryKind> kinds = seen.stream().flatMap(item -> item.values().stream()).toList();
        List<String> misses = new ArrayList<>();
        expected.has().stream().filter(kind -> !kinds.contains(kind)).forEach(kind -> misses.add("SAVED_KINDS_MISSING:" + kind.key()));
        expected.absent().stream().filter(kinds::contains).forEach(kind -> misses.add("SAVED_KINDS_PRESENT:" + kind.key()));
        return misses;
    }


    private String unsupported() {
        return "has an unsupported " + key().name();
    }
}
