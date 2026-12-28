package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.domain.BrowserFileLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** 통합 검사에서 브라우저가 받은 파일과 사이트에 올릴 파일의 사본을 흉내 낸다. 가장 늦게 넣은 파일이 가장 최근 파일이다. 파일마다 받은 대화를 적고 그 대화에만 보인다. */
public final class FakeBrowserFiles implements BrowserFileLink {

    private record Held(ReceivedFile file, byte[] body, Long conversationId) {
    }


    /** 지금 파일을 받으면 그 파일을 받은 것으로 적힐 대화다. */
    private final Supplier<Long> actedBy;
    private final List<Held> files = new ArrayList<>();
    /** 올리려고 보낸 사본이다. 보낸 차례다. */
    private final List<UploadFile> copies = new ArrayList<>();
    private boolean refusesCopies;
    private boolean downloading;
    private boolean broken;


    public FakeBrowserFiles() {
        this(() -> null);
    }


    public FakeBrowserFiles(Supplier<Long> actedBy) {
        this.actedBy = actedBy;
    }


    public synchronized void receive(String name, byte[] body) {
        files.add(new Held(new ReceivedFile("f" + files.size() + "-" + body.length, name, body.length, 1, false), body, actedBy.get()));
    }


    /** 비서의 마지막 조작보다 먼저 받아 둔 파일이다. */
    public synchronized void receivedEarlier(String name, byte[] body, long secondsAgo) {
        files.add(new Held(new ReceivedFile("e" + files.size() + "-" + body.length, name, body.length, secondsAgo, true), body, actedBy.get()));
    }


    /** 이름과 크기만 있는 파일이다. 본문을 읽으면 실패한다. 읽지 않고 거절하는지 볼 때 쓴다. */
    public synchronized void receiveUnread(String name, long size) {
        files.add(new Held(new ReceivedFile("u" + files.size(), name, size, 1, false), null, actedBy.get()));
    }


    public synchronized void downloading() {
        downloading = true;
    }


    /** 이 뒤로 본문 읽기가 실패한다. */
    public synchronized void breakReads() {
        broken = true;
    }


    /** 브라우저 서비스만 다시 떠 어느 대화가 받았는지 잊는다. 파일은 남는다. */
    public synchronized void forgetConversations() {
        files.replaceAll(held -> new Held(held.file(), held.body(), null));
    }


    /** 이 뒤로 사본 보내기가 실패한다. */
    public synchronized void breakCopies() {
        refusesCopies = true;
    }


    public synchronized List<UploadFile> copies() {
        return List.copyOf(copies);
    }


    /** 지우지 않고 남은 파일의 이름이다. */
    public synchronized List<String> names() {
        return files.stream().map(held -> held.file().name()).toList();
    }


    public synchronized void reset() {
        files.clear();
        copies.clear();
        refusesCopies = false;
        downloading = false;
        broken = false;
    }


    @Override
    public synchronized Reply<Latest> latest(Target target) {
        List<Held> own = own(target);
        return answer(own, downloading || own.isEmpty() ? null : own.getLast());
    }


    @Override
    public synchronized Reply<Latest> named(Target target, String name) {
        List<Held> own = own(target);
        return answer(own, own.stream().filter(held -> held.file().name().equals(name)).findFirst().orElse(null));
    }


    @Override
    public synchronized Reply<byte[]> read(Target target, ReceivedFile file) {
        byte[] body = own(target).stream().filter(held -> held.file().equals(file)).findFirst().orElseThrow().body();
        if (broken || body == null) {
            throw new IllegalStateException("browser file request failed");
        }
        return new Done<>(body);
    }


    @Override
    public synchronized Reply<Void> remove(Target target, ReceivedFile file) {
        files.removeIf(held -> held.file().equals(file) && target.conversationId().equals(held.conversationId()));
        return new Done<>(null);
    }


    @Override
    public synchronized Reply<Void> put(Target target, UploadFile file) {
        if (refusesCopies || target.conversationId() == null) {
            throw new IllegalStateException("browser file request failed");
        }
        copies.add(file);
        return new Done<>(null);
    }


    private List<Held> own(Target target) {
        return files.stream().filter(held -> target.conversationId().equals(held.conversationId())).toList();
    }


    private Reply<Latest> answer(List<Held> own, Held found) {
        return new Done<>(new Latest(Optional.ofNullable(found).map(Held::file), found == null && downloading, own.size() - (found == null ? 0 : 1),
            files.size() - own.size()));
    }
}
