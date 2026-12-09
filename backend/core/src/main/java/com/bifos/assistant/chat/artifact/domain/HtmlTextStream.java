package com.bifos.assistant.chat.artifact.domain;

import java.util.List;

/**
 * HTML 에서 사람이 읽는 글을 글자 흐름으로 뽑는다. 글자를 하나씩 받아 보이는 글자만 다음 받는 쪽에 넘긴다. {@link HtmlText#of} 도 이 규칙을 쓴다.
 *
 * <p>25MiB HTML 을 읽어도 원문이나 뽑은 글 전체를 메모리에 두지 않으려는 것이다(docs/features/agent/file-space-read/design.md 의 「글 풀기」).
 * 차례는 이렇다. 주석, 숨길 블록, 태그를 빼고(태그 자리는 공백, 줄을 바꾸는 태그 자리는 줄바꿈), 자주 쓰는 문자 참조를 풀고, 줄바꿈이 아닌
 * 공백을 하나로 접고, 줄마다 앞뒤 공백을 떼어 빈 줄을 버린다. 닫히지 않은 주석, 숨길 블록, 태그는 그 뒤를 모두 뺀다. 두 구현이 같은 글을 내는지는
 * {@code HtmlTextStreamTest} 가 흐름으로 바꾸기 전 구현과 맞춰 본다.
 */
public final class HtmlTextStream {
    private static final List<String> HIDDEN = List.of("script", "style", "noscript", "template");
    private static final List<String> BLOCK_END = List.of("/p", "/div", "/li", "/tr", "/h1", "/h2", "/h3", "/h4", "/h5", "/h6", "/section",
        "/article", "/table", "br", "br/");
    private static final List<String> ENTITIES = List.of("&amp;", "&lt;", "&gt;", "&quot;", "&apos;", "&nbsp;", "&#39;");
    private static final List<String> REPLACEMENTS = List.of("&", "<", ">", "\"", "'", " ", "'");
    /** 태그 이름은 이만큼만 모은다. 비교할 이름(숨길 블록과 줄을 바꾸는 태그)은 모두 이보다 짧다. */
    private static final int NAME_MAX = 16;


    private enum Mode {
        TEXT,
        /** {@code <} 를 본 뒤 */
        OPEN,
        /** {@code <!} 를 본 뒤 */
        BANG,
        /** {@code <!-} 를 본 뒤 */
        BANG_DASH,
        TAG,
        COMMENT,
        /** 숨길 블록 안. {@code </이름} 닫는 태그를 찾는다 */
        HIDDEN_TEXT,
        HIDDEN_OPEN,
        HIDDEN_NAME,
        /** 숨길 블록의 닫는 태그 이름 뒤의 {@code >} 를 기다린다 */
        HIDDEN_CLOSE
    }

    /** 글자 하나를 받는 쪽이다. 글자마다 상자에 담지 않으려고 {@code Consumer} 대신 쓴다. */
    @FunctionalInterface
    public interface CharSink {
        void accept(char ch);
    }


    private final CharSink out;
    private Mode mode = Mode.TEXT;
    private final StringBuilder name = new StringBuilder();
    private boolean nameDone;
    private int dashes;
    private String hidden;
    private int hiddenAt;
    private final StringBuilder entity = new StringBuilder();
    private boolean inSpace;
    private boolean lineStarted;
    private boolean emittedLine;
    private final StringBuilder trailing = new StringBuilder();


    /** @param out 보이는 글자를 받는 쪽. 줄 사이에는 {@code \n} 하나를 받는다 */
    public HtmlTextStream(CharSink out) {
        this.out = out;
    }


    /** 원문 글자 하나를 받는다. */
    public void accept(char ch) {
        switch (mode) {
            case TEXT -> {
                if (ch == '<') {
                    mode = Mode.OPEN;
                } else {
                    entityStage(ch);
                }
            }
            case OPEN -> {
                if (ch == '!') {
                    mode = Mode.BANG;
                } else if (ch == '/' || ch == '?' || Character.isLetter(ch)) {
                    startTag(String.valueOf(ch));
                } else {
                    // 글자로 쓴 < 다. 이 글자는 다시 처음부터 본다
                    mode = Mode.TEXT;
                    entityStage('<');
                    accept(ch);
                }
            }
            case BANG -> {
                if (ch == '-') {
                    mode = Mode.BANG_DASH;
                } else {
                    startTag("!");
                    accept(ch);
                }
            }
            case BANG_DASH -> {
                if (ch == '-') {
                    mode = Mode.COMMENT;
                    dashes = 0;
                } else {
                    startTag("!-");
                    accept(ch);
                }
            }
            case TAG -> tag(ch);
            case COMMENT -> comment(ch);
            case HIDDEN_TEXT, HIDDEN_OPEN, HIDDEN_NAME, HIDDEN_CLOSE -> hidden(ch);
        }
    }


    /** 원문이 끝났다. 닫히지 않은 태그, 주석, 숨길 블록은 버리고 {@code <} 하나로 끝났으면 그 글자를 남긴다. */
    public void end() {
        if (mode == Mode.OPEN) {
            entityStage('<');
        }
        flushEntity();
        if (inSpace) {
            inSpace = false;
            lineStage(' ');
        }
    }


    private void startTag(String head) {
        mode = Mode.TAG;
        name.setLength(0);
        name.append(head);
        nameDone = false;
    }


    private void tag(char ch) {
        if (ch == '>') {
            String found = hiddenName();
            if (found != null) {
                hidden = found;
                mode = Mode.HIDDEN_TEXT;
                return;
            }
            mode = Mode.TEXT;
            entityStage(blockEnd() ? '\n' : ' ');
            return;
        }
        if (Character.isWhitespace(ch)) {
            nameDone = true;
        } else if (!nameDone && name.length() < NAME_MAX) {
            name.append(ch);
        }
    }


    private void comment(char ch) {
        if (ch == '>' && dashes >= 2) {
            mode = Mode.TEXT;
            entityStage(' ');
        }
        dashes = ch == '-' ? dashes + 1 : 0;
    }


    /** {@code </이름} 다음에 공백, {@code >}, {@code /} 가 오고 그 뒤 첫 {@code >} 에서 숨길 블록이 끝난다. */
    private void hidden(char ch) {
        switch (mode) {
            case HIDDEN_OPEN -> {
                if (ch == '/') {
                    mode = Mode.HIDDEN_NAME;
                    hiddenAt = 0;
                } else {
                    mode = Mode.HIDDEN_TEXT;
                    hidden(ch);
                }
            }
            case HIDDEN_NAME -> {
                if (hiddenAt == hidden.length()) {
                    if (ch == '>' || ch == '/' || Character.isWhitespace(ch)) {
                        mode = Mode.HIDDEN_CLOSE;
                        hidden(ch);
                    } else {
                        mode = Mode.HIDDEN_TEXT;
                        hidden(ch);
                    }
                } else if (sameIgnoringCase(ch, hidden.charAt(hiddenAt))) {
                    hiddenAt++;
                } else {
                    mode = Mode.HIDDEN_TEXT;
                    hidden(ch);
                }
            }
            case HIDDEN_CLOSE -> {
                if (ch == '>') {
                    mode = Mode.TEXT;
                    entityStage(' ');
                }
            }
            default -> {
                if (ch == '<') {
                    mode = Mode.HIDDEN_OPEN;
                }
            }
        }
    }


    /** 여는 태그의 이름이 숨길 블록이고 그 뒤가 이름의 끝이면 그 이름이다. */
    private String hiddenName() {
        for (String candidate : HIDDEN) {
            // 이름은 공백이나 > 앞에서 끝나므로 이름 길이가 같으면 그 뒤가 공백이나 > 다
            if (name.length() >= candidate.length() && regionMatches(candidate)
                && (name.length() == candidate.length() || name.charAt(candidate.length()) == '/')) {
                return candidate;
            }
        }
        return null;
    }


    private boolean regionMatches(String candidate) {
        for (int at = 0; at < candidate.length(); at++) {
            if (!sameIgnoringCase(name.charAt(at), candidate.charAt(at))) {
                return false;
            }
        }
        return true;
    }


    /** {@link String#regionMatches(boolean, int, String, int, int)} 의 대소문자 무시와 같은 비교다. */
    private static boolean sameIgnoringCase(char left, char right) {
        if (left == right) {
            return true;
        }
        char upperLeft = Character.toUpperCase(left);
        char upperRight = Character.toUpperCase(right);
        return upperLeft == upperRight || Character.toLowerCase(upperLeft) == Character.toLowerCase(upperRight);
    }


    /** 태그 이름이 줄을 바꾸는 태그인가. 이름은 ASCII 대문자만 소문자로 보고 비교한다. 태그마다 새 글을 만들지 않으려고 글자로 비교한다. */
    private boolean blockEnd() {
        for (String candidate : BLOCK_END) {
            if (candidate.length() == name.length() && sameLowerAscii(candidate)) {
                return true;
            }
        }
        return false;
    }


    private boolean sameLowerAscii(String candidate) {
        for (int at = 0; at < candidate.length(); at++) {
            char c = name.charAt(at);
            if ((c >= 'A' && c <= 'Z' ? (char)(c + ('a' - 'A')) : c) != candidate.charAt(at)) {
                return false;
            }
        }
        return true;
    }


    /** 자주 쓰는 문자 참조를 푼다. 맞을 수 없게 되면 모은 글자를 그대로 넘기고 그 뒤 글자는 다시 본다. 글자마다 새 글을 만들지 않고 비교한다. */
    private void entityStage(char ch) {
        if (entity.isEmpty()) {
            if (ch == '&') {
                entity.append(ch);
            } else {
                spaceStage(ch);
            }
            return;
        }
        entity.append(ch);
        boolean prefix = false;
        for (int at = 0; at < ENTITIES.size(); at++) {
            String candidate = ENTITIES.get(at);
            if (!startsWithEntity(candidate)) {
                continue;
            }
            if (candidate.length() == entity.length()) {
                entity.setLength(0);
                String replaced = REPLACEMENTS.get(at);
                for (int index = 0; index < replaced.length(); index++) {
                    spaceStage(replaced.charAt(index));
                }
                return;
            }
            prefix = true;
        }
        if (!prefix) {
            String sofar = entity.toString();
            entity.setLength(0);
            spaceStage('&');
            for (int index = 1; index < sofar.length(); index++) {
                entityStage(sofar.charAt(index));
            }
        }
    }


    /** 모은 글자가 그 문자 참조의 앞부분인가. */
    private boolean startsWithEntity(String candidate) {
        if (candidate.length() < entity.length()) {
            return false;
        }
        for (int at = 0; at < entity.length(); at++) {
            if (candidate.charAt(at) != entity.charAt(at)) {
                return false;
            }
        }
        return true;
    }


    private void flushEntity() {
        String sofar = entity.toString();
        entity.setLength(0);
        for (char ch : sofar.toCharArray()) {
            spaceStage(ch);
        }
    }


    /** 공백, 탭, 세로 탭, 폼 피드, CR 이 이어지면 공백 하나로 접는다. */
    private void spaceStage(char ch) {
        if (ch == ' ' || ch == '\t' || ch == 0x0B || ch == '\f' || ch == '\r') {
            inSpace = true;
            return;
        }
        if (inSpace) {
            inSpace = false;
            lineStage(' ');
        }
        lineStage(ch);
    }


    /**
     * 줄마다 앞뒤 공백을 떼고 빈 줄을 버린 뒤 줄 사이에 줄바꿈 하나를 둔다. 공백 판정은 {@link String#strip} 과 같다.
     *
     * <p>줄 끝 공백인지는 다음 글자를 봐야 알아 {@code trailing} 에 모은다. 앞 단계가 접지 않는 공백(전각 공백 같은)만 쌓이므로 25MiB 파일이 모두 그런
     * 공백이어도 약 16MB 다.
     */
    private void lineStage(char ch) {
        if (ch == '\n') {
            lineStarted = false;
            trailing.setLength(0);
            return;
        }
        if (Character.isWhitespace(ch)) {
            if (lineStarted) {
                trailing.append(ch);
            }
            return;
        }
        if (!lineStarted) {
            if (emittedLine) {
                out.accept('\n');
            }
            lineStarted = true;
            emittedLine = true;
        }
        for (int at = 0; at < trailing.length(); at++) {
            out.accept(trailing.charAt(at));
        }
        trailing.setLength(0);
        out.accept(ch);
    }
}
