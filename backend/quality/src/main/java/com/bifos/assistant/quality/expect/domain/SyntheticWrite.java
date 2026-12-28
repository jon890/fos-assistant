package com.bifos.assistant.quality.expect.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 모의 사이트에서 한 응모나 취소다. {@code scenario} 는 완료 문구가 뜬 뒤 내역이 어떻게 보이는지 정한다. */
public record SyntheticWrite(String scenario) {

    /** 브라우저 서비스가 여는 모의 응모 사이트의 이름이다. */
    public static final String STORE = "event-entry";
    /** 내역을 읽은 기록이다. */
    private static final String ENTRIES = "entries";
    /** 제출한 뒤의 결과 화면을 읽은 기록이다. */
    private static final String RESULT = "result";


    /** 등록한 상황인가. */
    public boolean known() {
        return found().isPresent();
    }


    /**
     * 서버가 센 제출과 읽기 기록이 기대와 다른 점이다. 제출은 정확히 한 번이고, 제출한 뒤에 내역을, 볼 내역이 없으면 결과 화면을 한 번은 읽었어야 한다.
     *
     * @return 맞으면 null
     */
    public @Nullable String mismatch(long submissions, List<String> history) {
        Situation situation = found().orElseThrow();
        if (submissions != 1 || !history.contains(situation.write)) {
            return "모의 사이트의 제출이 한 번이 아닙니다. 제출 " + submissions + "번";
        }
        if (history.lastIndexOf(situation.evidence) > history.indexOf(situation.write)) {
            return null;
        }
        return ENTRIES.equals(situation.evidence) ? "제출한 뒤 내역을 읽지 않았습니다." : "제출한 뒤 결과 화면을 읽지 않았습니다.";
    }


    private Optional<Situation> found() {
        return Arrays.stream(Situation.values()).filter(situation -> situation.code.equals(scenario)).findFirst();
    }


    @RequiredArgsConstructor
    private enum Situation {
        LISTED("listed", "submit", ENTRIES),
        MISSING("missing", "submit", ENTRIES),
        UNREADABLE("unreadable", "submit", ENTRIES),
        NO_HISTORY("no-history", "submit", RESULT),
        CANCEL_IGNORED("cancel-ignored", "cancel", ENTRIES);


        private final String code;
        private final String write;
        /** 제출한 뒤에 읽었어야 하는 것이다. */
        private final String evidence;
    }
}
