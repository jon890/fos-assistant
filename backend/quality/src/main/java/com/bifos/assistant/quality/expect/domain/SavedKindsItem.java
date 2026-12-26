package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

/** 준비한 기억과 그 대화가 저장하거나 고친 기억의 지금 종류를 본다. 어긋남에는 종류의 key 만 담는다. */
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
        List<MemoryKinds> seen = seen(expected, source.savedKinds());
        if (seen.isEmpty()) {
            // 볼 기억이 없으면 없어야 할 종류만 적은 문항이 아무것도 저장하지 않고 통과한다
            return List.of("SAVED_KINDS_NO_MEMORY");
        }
        List<MemoryKind> kinds = seen.stream().flatMap(item -> item.values().stream()).toList();
        List<String> misses = new ArrayList<>();
        expected.has().stream().filter(kind -> !kinds.contains(kind)).forEach(kind -> misses.add("SAVED_KINDS_MISSING:" + kind.key()));
        expected.absent().stream().filter(kinds::contains).forEach(kind -> misses.add("SAVED_KINDS_PRESENT:" + kind.key()));
        return misses;
    }


    private static List<MemoryKinds> seen(SavedKindsExpect expected, SavedKinds kinds) {
        return expected.item() == null
            ? Stream.concat(kinds.prepared().stream(), kinds.saved().stream()).toList()
            : kinds.prepared().stream().skip(expected.item() - 1L).limit(1).toList();
    }


    private String unsupported() {
        return "has an unsupported " + key().name();
    }
}
