package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.domain.BrowserFileLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 통합 검사에서 브라우저가 받은 파일을 흉내 낸다. 가장 늦게 넣은 파일이 가장 최근 파일이다. */
public final class FakeBrowserFiles implements BrowserFileLink {

    private record Held(ReceivedFile file, byte[] body) {
    }


    private final List<Held> files = new ArrayList<>();
    private boolean downloading;
    private boolean broken;


    public synchronized void receive(String name, byte[] body) {
        files.add(new Held(new ReceivedFile("f" + files.size() + "-" + body.length, name, body.length, 1, false), body));
    }


    /** 비서의 마지막 조작보다 먼저 받아 둔 파일이다. */
    public synchronized void receivedEarlier(String name, byte[] body, long secondsAgo) {
        files.add(new Held(new ReceivedFile("e" + files.size() + "-" + body.length, name, body.length, secondsAgo, true), body));
    }


    /** 이름과 크기만 있는 파일이다. 본문을 읽으면 실패한다. 읽지 않고 거절하는지 볼 때 쓴다. */
    public synchronized void receiveUnread(String name, long size) {
        files.add(new Held(new ReceivedFile("u" + files.size(), name, size, 1, false), null));
    }


    public synchronized void downloading() {
        downloading = true;
    }


    /** 이 뒤로 본문 읽기가 실패한다. */
    public synchronized void breakReads() {
        broken = true;
    }


    /** 지우지 않고 남은 파일의 이름이다. */
    public synchronized List<String> names() {
        return files.stream().map(held -> held.file().name()).toList();
    }


    public synchronized void reset() {
        files.clear();
        downloading = false;
        broken = false;
    }


    @Override
    public synchronized Latest latest(Target target) {
        if (downloading || files.isEmpty()) {
            return new Latest(Optional.empty(), downloading, files.size());
        }
        return new Latest(Optional.of(files.getLast().file()), false, files.size() - 1);
    }


    @Override
    public synchronized Latest named(Target target, String name) {
        return new Latest(files.stream().map(Held::file).filter(file -> file.name().equals(name)).findFirst(), downloading, Math.max(0, files.size() - 1));
    }


    @Override
    public synchronized byte[] read(Target target, ReceivedFile file) {
        byte[] body = files.stream().filter(held -> held.file().equals(file)).findFirst().orElseThrow().body();
        if (broken || body == null) {
            throw new IllegalStateException("browser file request failed");
        }
        return body;
    }


    @Override
    public synchronized void remove(Target target, ReceivedFile file) {
        files.removeIf(held -> held.file().equals(file));
    }
}
