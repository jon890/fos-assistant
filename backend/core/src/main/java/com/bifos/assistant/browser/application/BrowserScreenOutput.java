package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserScreenSink;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import lombok.RequiredArgsConstructor;

/** 느린 웹 쓰기가 서비스의 입력 확인을 막지 않게 한다. 대기 중인 그림은 최신 한 장만 남긴다. */
@RequiredArgsConstructor
final class BrowserScreenOutput {
    private final BrowserScreenSink sink;
    private final BackgroundTasks background;
    private final Runnable lost;
    private final Runnable frameWritten;
    private final Deque<Event> controls = new ArrayDeque<>();
    private Event frame;
    private boolean dialogShown;
    private boolean started;
    private boolean stopped;


    /** 아직 쓰지 않은 앞 탭의 그림을 버렸으면 새 탭의 그림을 바로 요청할 수 있다. */
    synchronized boolean attached() {
        boolean discarded = frame != null;
        frame = null;
        controls.removeIf(event -> "screen".equals(event.name()) || "dialog".equals(event.name()));
        if (dialogShown) {
            offer("dialog", Map.of("open", false));
        }
        return discarded;
    }


    synchronized void offer(String name, Object data) {
        if (stopped) {
            return;
        }
        Event event = new Event(name, data);
        if ("frame".equals(name)) {
            frame = event;
        } else if (controls.size() < 128) {
            controls.addLast(event);
        } else {
            throw new IllegalStateException("screen output full");
        }
        if (!started) {
            started = true;
            background.start("browser-screen-write", this::write);
        } else {
            notifyAll();
        }
    }


    private void write() {
        try {
            Event event;
            while ((event = next()) != null) {
                if (!sink.send(event.name(), event.data())) {
                    lost.run();
                    return;
                }
                if ("frame".equals(event.name())) {
                    frameWritten.run();
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            lost.run();
        } catch (RuntimeException ex) {
            lost.run();
        }
    }


    private synchronized Event next() throws InterruptedException {
        while (!stopped && controls.isEmpty() && frame == null) {
            wait();
        }
        Event event = controls.pollFirst();
        if (event != null && "dialog".equals(event.name())) {
            dialogShown = event.data() instanceof Map<?, ?> dialog && Boolean.TRUE.equals(dialog.get("open"));
        }
        if (event == null) {
            event = frame;
            frame = null;
        }
        return event;
    }


    synchronized void stop() {
        stopped = true;
        controls.clear();
        frame = null;
        notifyAll();
    }


    private record Event(String name, Object data) {
    }
}
