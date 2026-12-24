package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import com.bifos.assistant.quality.expect.domain.KnowledgeLeft.SiteOverlay;
import com.bifos.assistant.quality.expect.domain.KnowledgeLeftExpect.LineExpect;
import java.util.ArrayList;
import java.util.List;

/** 문항이 남긴 overlay 의 줄 종류와 글, 주제 요령의 수를 본다. 어긋남에는 사용자가 고른 글을 담지 않는다. */
public final class KnowledgeLeftItem extends ExpectItem<KnowledgeLeftExpect> {

    public KnowledgeLeftItem() {
        super(ExpectKeys.KNOWLEDGE_LEFT);
    }


    @Override
    public String problem(KnowledgeLeftExpect expected) {
        boolean valid = expected.site() != null && !expected.site().isBlank() && expected.overlays() >= 0 && expected.topics() >= 0
            && (expected.overlays() > 0 || expected.lines().isEmpty())
            && expected.lines().stream().allMatch(line -> line.kind() != null && !line.includes().isEmpty());
        return valid ? null : "has an unsupported knowledgeLeft";
    }


    @Override
    public List<String> misses(KnowledgeLeftExpect expected, ExpectSource source) {
        KnowledgeLeft left = source.knowledgeLeft();
        List<SiteOverlay> overlays = left.overlays().stream().filter(item -> item.site().equals(expected.site())).toList();
        List<TaskOverlay.Line> lines = new ArrayList<>(overlays.stream().flatMap(item -> item.lines().stream()).toList());
        List<String> misses = new ArrayList<>();
        if (overlays.size() != expected.overlays()) {
            misses.add("OVERLAYS:" + expected.overlays() + "/" + overlays.size());
        }
        expected.absent().stream().filter(word -> lines.stream().anyMatch(line -> text(line).contains(word))).forEach(word -> misses.add("OVERLAY_ABSENT:" + word));
        for (int index = 0; index < expected.lines().size(); index++) {
            LineExpect wanted = expected.lines().get(index);
            TaskOverlay.Line found = lines.stream().filter(line -> matches(wanted, line)).findFirst().orElse(null);
            if (found == null) {
                misses.add("OVERLAY_LINE_MISSING:" + (index + 1) + ":" + wanted.kind());
            } else {
                lines.remove(found);
            }
        }
        if (!expected.lines().isEmpty() && !lines.isEmpty()) {
            misses.add("OVERLAY_LINES_LEFT:" + lines.size());
        }
        if (left.topics() != expected.topics()) {
            misses.add("TOPICS:" + expected.topics() + "/" + left.topics());
        }
        return misses;
    }


    private static boolean matches(LineExpect wanted, TaskOverlay.Line line) {
        return wanted.kind() == line.kind() && wanted.includes().stream()
            .allMatch(words -> List.of(words.split("\\|")).stream().anyMatch(text(line)::contains));
    }


    private static String text(TaskOverlay.Line line) {
        return line.about() + " " + line.text();
    }
}
