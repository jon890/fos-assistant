package com.bifos.assistant.memory.taskknowledge.domain;

import java.util.Optional;
import java.util.regex.Pattern;

/** 실행 기록에 남은 배포본과 DB 파일 참조를 해석한다. */
public record PlaybookReadRef(String site, Long fileId, String section, String version) {


    private static final Pattern REPO = Pattern.compile("repo:([a-z0-9-]+)#([a-z0-9-]+)@([0-9a-f]{8})");
    private static final Pattern FILE = Pattern.compile("file:([1-9][0-9]{0,18})#([a-z0-9-]+)@r([1-9][0-9]{0,9})");

    public static Optional<PlaybookReadRef> parse(String raw) {
        var repo = REPO.matcher(raw);
        if (repo.matches()) {
            return Optional.of(new PlaybookReadRef(repo.group(1), null, repo.group(2), repo.group(3)));
        }
        var file = FILE.matcher(raw);
        if (!file.matches()) {
            return Optional.empty();
        }
        try {
            Long id = Long.valueOf(file.group(1));
            Integer.parseInt(file.group(3));
            return Optional.of(new PlaybookReadRef(null, id, file.group(2), file.group(3)));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }


    public boolean isFile() {
        return fileId != null;
    }


    public String versionTag() {
        return isFile() ? "file:" + fileId + "@r" + version : version;
    }


    public boolean isIndex() {
        return "index".equals(section);
    }
}
