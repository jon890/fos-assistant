package com.bifos.assistant.instruction.application.service;

import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.shared.cache.RefreshableCaches;
import com.bifos.assistant.shared.cache.Refreshable;
import org.springframework.stereotype.Service;

/**
 * 메모리의 지시문 한 벌을 관리자가 다시 읽게 등록한다. 판 번호를 올리지 않고 DB 의 글을 직접 고쳤을 때 쓴다.
 *
 * <p>비우지 않고 다시 읽어 바꿔 끼운다. 지금 글이 온전하지 않으면 앞의 한 벌이 남아 실행이 멈추지 않는다.
 */
@Service
public class InstructionRefresh implements Refreshable {

    private final InstructionSets sets;


    public InstructionRefresh(InstructionSets sets, RefreshableCaches caches) {
        this.sets = sets;
        caches.register(this);
    }


    @Override
    public String name() {
        return "instructions";
    }


    @Override
    public int size() {
        return sets.size();
    }


    @Override
    public void refresh() {
        sets.reload();
    }
}
