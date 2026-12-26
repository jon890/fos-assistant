package com.bifos.assistant.quality.expect.domain;

import java.util.List;

/** 작업 지식에서 그 절의 본문을 읽었는지 본다. */
public final class SectionsReadItem extends TextsItem {

    public SectionsReadItem() {
        super(ExpectKeys.SECTIONS_READ);
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        List<String> read = source.conversation().knowledgeRefs();
        return expected.stream().filter(section -> !read.contains(section)).map(section -> "SECTION_NOT_READ:" + section).toList();
    }
}
