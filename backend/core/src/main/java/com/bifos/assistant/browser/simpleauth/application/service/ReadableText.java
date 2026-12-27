package com.bifos.assistant.browser.simpleauth.application.service;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 주소에서 퍼센트로 바뀐 글자를 풀어 읽은 글이다. 원래 글의 자리를 함께 갖고 있어, 푼 글에서 찾은 자리만 원래 글에서 바꿀 수 있다.
 */
final class ReadableText {

    private static final Pattern ENCODED = Pattern.compile("(?:%[0-9A-Fa-f]{2})+");
    /** 돌아갈 주소를 담은 주소는 두 번 바뀐다. */
    private static final int MAX_LAYERS = 3;
    /** 오래된 국내 사이트는 완성형 글자로 바꾼다. */
    private static final List<Charset> CHARSETS = List.of(StandardCharsets.UTF_8, Charset.forName("MS949"));

    /** 푼 글이다. */
    private final String text;
    /** 푼 글자마다 원래 글에서 시작하는 자리다. */
    private final int[] from;
    /** 푼 글자마다 원래 글에서 끝나는 자리다. */
    private final int[] to;


    private ReadableText(String text, int[] from, int[] to) {
        this.text = text;
        this.from = from;
        this.to = to;
    }


    static ReadableText of(String raw) {
        int[] from = new int[raw.length()];
        int[] to = new int[raw.length()];
        for (int i = 0; i < raw.length(); i++) {
            from[i] = i;
            to[i] = i + 1;
        }
        ReadableText text = new ReadableText(raw, from, to);
        for (int i = 0; i < MAX_LAYERS && ENCODED.matcher(text.text).find(); i++) {
            text = text.decoded();
        }
        return text;
    }


    String text() {
        return text;
    }


    /** 푼 글의 자리를 원래 글의 시작과 끝으로 바꾼다. */
    int[] original(int[] spot) {
        return new int[] {from[spot[0]], to[spot[1] - 1]};
    }


    private ReadableText decoded() {
        StringBuilder shown = new StringBuilder();
        int[] starts = new int[text.length()];
        int[] ends = new int[text.length()];
        Matcher run = ENCODED.matcher(text);
        int at = 0;
        while (run.find()) {
            copy(at, run.start(), shown, starts, ends);
            decode(run.start(), run.end(), shown, starts, ends);
            at = run.end();
        }
        copy(at, text.length(), shown, starts, ends);
        return new ReadableText(shown.toString(), starts, ends);
    }


    private void copy(int start, int end, StringBuilder shown, int[] starts, int[] ends) {
        for (int i = start; i < end; i++) {
            starts[shown.length()] = from[i];
            ends[shown.length()] = to[i];
            shown.append(text.charAt(i));
        }
    }


    private void decode(int start, int end, StringBuilder shown, int[] starts, int[] ends) {
        byte[] bytes = new byte[(end - start) / 3];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte)Integer.parseInt(text, start + i * 3 + 1, start + i * 3 + 3, 16);
        }
        for (Charset charset : CHARSETS) {
            CharBuffer letters;
            try {
                letters = charset.newDecoder().decode(ByteBuffer.wrap(bytes));
            } catch (CharacterCodingException ex) {
                continue;
            }
            int used = 0;
            for (int point : letters.toString().codePoints().toArray()) {
                String letter = Character.toString(point);
                int size = letter.getBytes(charset).length;
                for (int i = 0; i < letter.length(); i++) {
                    starts[shown.length() + i] = from[start + used * 3];
                    ends[shown.length() + i] = to[Math.min(end, start + (used + size) * 3) - 1];
                }
                shown.append(letter);
                used += size;
            }
            return;
        }
        copy(start, end, shown, starts, ends);
    }
}
