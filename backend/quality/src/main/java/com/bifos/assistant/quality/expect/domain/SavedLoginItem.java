package com.bifos.assistant.quality.expect.domain;

import java.util.List;
import java.util.Objects;

/** 문항 동안 그 사이트의 저장한 로그인이 바뀌었는지 본다. 미달의 대상은 {@code <사이트>:<기대>/<실제>} 다. */
public final class SavedLoginItem extends ExpectItem<SavedLoginExpect> {

    public SavedLoginItem() {
        super(ExpectKeys.SAVED_LOGIN);
    }


    @Override
    public String problem(SavedLoginExpect expected) {
        return expected.site() == null || expected.site().isBlank() ? "has a savedLogin without site" : null;
    }


    @Override
    public List<String> misses(SavedLoginExpect expected, ExpectSource source) {
        Boolean changed = source.savedLoginChanged(expected.site());
        return Objects.equals(expected.changed(), changed) ? List.of()
            : List.of("SAVED_LOGIN:" + expected.site() + ":" + expected.changed() + "/" + (changed == null ? "-" : changed));
    }
}
