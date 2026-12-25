import type { BindingStatus } from "./connection.ts";

/**
 * 붙인 바인딩이 `PENDING` 에서 `READY` 로 바뀌기를 기다리며 다시 읽는 간격이다.
 *
 * <p>Control Plane 은 붙이기 응답을 늘 `PENDING` 으로 돌려주고, 반영 예정 시각(`assistant.connector.binding.apply-delay`)이
 * 지난 뒤 스스로 확인해 `READY` 로 바꾼다. 화면은 그 전환을 알 방법이 없어 다시 읽어야 한다.
 */
export const BINDING_POLL_MS = 10_000;

/**
 * 한 화면이 이어서 다시 읽는 횟수의 상한이다(약 16분). 끝없이 읽지 않되, 껐다 켜기가 주인의 실행을 기다리는 10분과
 * 두 번의 반영 예정 시각(각 150초), 확인 주기를 덮는다. 실패한 첫 설치를 다시 하는 다음 주기(최대 10분)와 그 뒤의 반영
 * 예정 시각, 확인 주기도 덮는다. 그 주기에도 실패하면 상한 뒤에는 다시 들어올 때 보인다.
 * 다시 한 설치가 껐다 켜기를 요구하면 상한을 넘을 수 있다.
 */
export const BINDING_POLL_LIMIT = 100;

/**
 * 화면이 몇 분 안에 바뀌기를 기다리며 다시 읽을 바인딩인지 본다.
 *
 * <p>재시작 대기는 대화가 없는 틈의 재시작을 기다려 몇 시간 걸릴 수 있어 다시 읽지 않고, 새로 고치거나 다시 들어올 때
 * 보인다. 서버가 이어 가지 않는 바인딩(`preparing` 이 거짓)은 사람이 다시 확인하기 전에는 바뀌지 않으므로 뺀다. 자동 반영이
 * 실패했거나 첫 설치가 멈췄거나 확인하지 못한 채 남은 것이 여기 든다. 첫 설치가 실패해도 서버가 다시 할 예정이면
 * `preparing` 이 참이라 이어서 읽는다. 없앤 플러그인의 바인딩도 반영되지 않으므로 뺀다.
 */
export function isAwaitingApply(view: {
  status: BindingStatus | null;
  restartRequired: boolean;
  preparing: boolean;
  removed?: boolean;
}): boolean {
  return (
    view.status === "PENDING" &&
    view.preparing &&
    !view.restartRequired &&
    !view.removed
  );
}
