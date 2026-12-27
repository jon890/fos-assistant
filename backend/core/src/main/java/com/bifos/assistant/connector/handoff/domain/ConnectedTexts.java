package com.bifos.assistant.connector.handoff.domain;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;

/**
 * 연결 카드를 마친 뒤의 글이다. 연결한 뒤 할 일이 있는지는 서버가 정하지 않고, 사용자가 쓴 글을 비서에게 다시 주어 비서가 정하게 한다
 * (docs/features/connectors/chat-service-connection/spec.md 의 REQ2).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConnectedTexts {

    /** 연결은 끝났고 플러그인을 쓸 준비가 남았을 때의 알림 줄이다. 걸리는 시간은 약속하지 않는다. */
    public static final String WAITING = "연결됐어요. 준비가 끝나면 이어서 할게요.";

    private static final String READ_AGAIN = "연결한 뒤 할 일은 사용자가 쓴 글을 다시 읽고 정해 주세요. 아직 하지 않은 일이 있거나 카드를 띄우며 이어서 하겠다고 알린 일이 있으면 지금 하고, "
        + "없으면 연결됐고 이제 쓸 수 있다고만 짧게 답해 주세요. 이미 끝낸 일은 다시 하지 않고, 뒤에 쓴 글이 앞의 부탁을 바꾸거나 그만두게 했으면 뒤의 글을 따라 주세요. "
        + "신청, 게시, 구매, 삭제는 사용자의 글에 분명히 적힌 것만 해 주세요.";


    /**
     * 카드를 마친 뒤 비서에게 주는 글이다. 연결 카드가 아니면 그 종류의 마침 글 그대로다.
     *
     * @param site 글에서 그 일을 가리키는 이름
     * @param requests 그 일을 부탁한 글부터 카드를 닫을 때까지 사용자가 쓴 글이다. 보낸 순서다. 찾지 못했으면 비어 있고 비서가 앞 대화로 정한다. 연결 카드일 때만 읽는다
     */
    public static String resume(ConnectorAction action, String site, Supplier<List<String>> requests) {
        String done = action.handoff().need().doneFor(site, action.paymentRootId() != null);
        if (action.handoff().need() != HandoffNeed.CONNECTION && ServiceConnectArgs.of(action).isEmpty()) {
            return done;
        }
        List<String> said = requests.get();
        String listed = IntStream.range(0, said.size()).mapToObj(index -> (index + 1) + ". " + said.get(index)).collect(Collectors.joining("\n"));
        return done + "\n\n" + READ_AGAIN + (said.isEmpty() ? "" : "\n\n[사용자가 쓴 글, 보낸 순서]\n" + listed);
    }


    /** 준비는 끝났지만 이어 가는 답을 열 수 없을 때의 알림 줄이다. */
    public static String notContinued(String title) {
        return title + " 연결은 끝났지만 앞서 부탁한 일을 이어 가지 못했어요. 다시 말씀해 주세요.";
    }


    /** 준비가 끝났지만 답을 받지 못한 사용자 글이 남아 이어 가지 않고 기다림을 끝냈을 때의 알림 줄이다. */
    public static String notAutomatic(String title) {
        return title + " 연결이 끝나 이제 쓸 수 있어요. 앞서 부탁한 일은 저절로 이어서 하지 않았으니, 필요하면 다시 말씀해 주세요.";
    }


    /** 기다리던 일을 안내받은 답이 실패했을 때의 알림 줄이다. 그 답이 일을 어디까지 했는지는 모른다. */
    public static String answerFailed(String title) {
        return "답을 마치지 못했어요. " + title + " 연결 뒤에 하려던 일은 저절로 이어서 하지 않으니, 필요하면 다시 말씀해 주세요.";
    }


    /** 플러그인을 쓸 준비를 마치지 못했을 때의 알림 줄이다. */
    public static String failed(String title) {
        return title + " 연결은 끝났지만 쓸 준비를 마치지 못했어요. 외부 서비스 연결에서 다시 확인한 뒤 말씀해 주세요.";
    }
}
