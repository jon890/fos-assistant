/** 화면에 보이는 값과 그 앞의 값이다. `failed` 는 저장하지 못해 확인된 값으로 돌아왔다는 뜻이다. */
export type LatestSaveState<T> = {
  shown: T;
  previous: T | null;
  failed: boolean;
};

/**
 * 누르면 화면을 먼저 바꾸고 저장하는 값의 차례를 지킨다(docs/features/platform/ui-redesign/design.md 의 "실패와 일관성").
 *
 * <p>요청은 한 번에 하나만 보낸다. 보내는 동안 또 고르면 앞의 요청이 끝난 뒤 마지막 값만 보낸다. 마지막 요청이 실패하면
 * 저장이 확인된 값으로 돌아간다. `send` 는 저장했으면 `true` 를 준다. 던지면 저장하지 못한 것으로 본다. `dismiss` 는 이미 본
 * 실패 알림을 지운다.
 */
export function createLatestSave<T>(
  initial: T,
  send: (value: T) => Promise<boolean>,
  onChange: (state: LatestSaveState<T>) => void,
): { choose: (value: T) => void; dismiss: () => void } {
  let state: LatestSaveState<T> = {
    shown: initial,
    previous: null,
    failed: false,
  };
  let confirmed = initial;
  let sending = false;

  function update(next: LatestSaveState<T>): void {
    state = next;
    onChange(next);
  }

  async function save(): Promise<void> {
    sending = true;
    let sent: T;
    do {
      sent = state.shown;
      if (await send(sent).catch(() => false)) confirmed = sent;
      // 보내는 동안 다른 값을 골랐으면 돌아가지 않고 그 값을 보낸다.
    } while (state.shown !== sent);
    sending = false;
    if (state.shown !== confirmed)
      update({ shown: confirmed, previous: null, failed: true });
  }

  return {
    choose(value) {
      if (value === state.shown) return;
      update({ shown: value, previous: state.shown, failed: false });
      if (!sending) void save();
    },
    dismiss() {
      if (state.failed) update({ ...state, failed: false });
    },
  };
}
