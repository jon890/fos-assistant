/** 화면에 보이는 값과 그 앞의 값이다. `failed` 는 저장하지 못해 확인된 값으로 돌아왔다는 뜻이다. */
export type LatestSaveState<T> = {
  shown: T;
  previous: T | null;
  failed: boolean;
};

export type LatestSave<T> = {
  choose: (value: T) => void;
  align: (read: () => Promise<T | null>) => void;
  dismiss: () => void;
};

/**
 * 누르면 화면을 먼저 바꾸고 저장하는 값의 차례를 지킨다(docs/features/platform/ui-redesign/design.md 의 "실패와 일관성").
 *
 * <p>요청은 한 번에 하나만 보낸다. 보내는 동안 또 고르면 앞의 요청이 끝난 뒤 마지막 값만 보낸다. 마지막 요청이 실패하면
 * 저장이 확인된 값으로 돌아간다.
 *
 * <p>`send` 는 요청이 끝난 뒤 저장돼 있는 값을 준다. 보낸 값과 다르면 저장하지 못한 것이다. 저장된 값이 그대로이거나 모르면
 * `null` 을 준다. 던진 것도 `null` 로 본다. `align` 은 저장된 값을 읽어 화면을 맞춘다. 고르는 요청과 같은 차례를 지키고,
 * 실패하면 알리지 않고 화면을 그대로 둔다. `dismiss` 는 이미 본 실패 알림을 지운다.
 */
export function createLatestSave<T>(
  initial: T,
  send: (value: T) => Promise<T | null>,
  onChange: (state: LatestSaveState<T>) => void,
): LatestSave<T> {
  let state: LatestSaveState<T> = {
    shown: initial,
    previous: null,
    failed: false,
  };
  let confirmed = initial;
  let sending = false;
  /** 지금 차례의 요청을 시작한 뒤에 고른 값이 있다. */
  let chosen = false;

  function update(next: LatestSaveState<T>): void {
    state = next;
    onChange(next);
  }

  async function confirm(request: Promise<T | null>): Promise<void> {
    const stored = await request.catch(() => null);
    if (stored !== null) confirmed = stored;
  }

  async function save(): Promise<void> {
    sending = true;
    let sent: T;
    do {
      sent = state.shown;
      await confirm(send(sent));
      // 보내는 동안 다른 값을 골랐으면 돌아가지 않고 그 값을 보낸다.
    } while (state.shown !== sent);
    sending = false;
    if (state.shown !== confirmed)
      update({ shown: confirmed, previous: null, failed: true });
  }

  async function alignTo(read: () => Promise<T | null>): Promise<void> {
    sending = true;
    chosen = false;
    await confirm(read());
    sending = false;
    if (state.shown === confirmed) return;
    if (chosen) await save();
    else update({ shown: confirmed, previous: null, failed: false });
  }

  return {
    choose(value) {
      if (value === state.shown) return;
      chosen = true;
      update({ shown: value, previous: state.shown, failed: false });
      if (!sending) void save();
    },
    align(read) {
      if (!sending) void alignTo(read);
    },
    dismiss() {
      if (state.failed) update({ ...state, failed: false });
    },
  };
}
