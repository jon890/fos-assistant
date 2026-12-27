// 비서의 동작이 다른 탭의 창에 막힌 동안 원격 화면이 보여 줄 탭을 정한다.
// 막힌 탭은 그림도 입력도 멈춰, 사람이 창에 답하려면 창이 뜬 탭을 봐야 한다. 비서가 다루는 지금 탭은 바꾸지 않는다.

export interface Blocked {
  /** 막힌 탭이다. */
  tabId: string;
  /** 막은 창이 뜬 탭이다. */
  askingTabId: string;
  /** 막힌 탭과 렌더러를 함께 쓸 수 있는 다른 탭들이다. */
  tabs: string[];
}

export class BlockedTab {
  private block?: Blocked & {
    open: (tabId: string) => boolean;
    ended: AbortController;
  };
  private readonly listeners = new Set<() => void>();

  /**
   * 탭이 막혔다고 적는다. 막힌 탭의 렌더러가 다시 답하면 스스로 지운다.
   * 창 번호로 끝을 정하지 않는다. 같은 스크립트가 창을 이어서 띄우면 첫 창에 답해도 탭은 아직 막혀 있다.
   *
   * @param open 그 탭에 창이 떠 있는가
   * @param answered 막힌 탭의 렌더러가 답하면 끝난다
   */
  enter(
    blocked: Blocked,
    open: (tabId: string) => boolean,
    answered: (signal: AbortSignal) => Promise<void>,
  ): void {
    if (this.block?.tabId === blocked.tabId) {
      this.block.tabs = blocked.tabs;
      return;
    }
    this.block?.ended.abort();
    const block = { ...blocked, open, ended: new AbortController() };
    this.block = block;
    // 탭이 닫히거나 연결이 끊겨도 더는 막힌 것으로 보지 않는다. 아직 막혀 있으면 다음 동작이 다시 적는다
    const free = () => {
      if (this.block !== block) return;
      this.block = undefined;
      this.changed();
    };
    void answered(block.ended.signal).then(free, free);
    this.changed();
  }

  /** 지금 탭이 막혀 있으면 대신 보여 줄, 창이 떠 있는 탭이다. 보여 주던 탭에 창이 있으면 바꾸지 않는다. */
  asking(currentTabId: string): string | undefined {
    const block = this.block;
    if (block?.tabId !== currentTabId) return;
    const tabId = [block.askingTabId, ...block.tabs].find(block.open);
    if (tabId) block.askingTabId = tabId;
    return tabId;
  }

  /** 지금 탭이 막혀 있으면 창이 떠 있는 탭 모두다. 화면을 읽을 때 알린 창이 보여 주는 탭의 창이 아닐 수 있다. */
  askingTabs(currentTabId: string): string[] {
    const block = this.block;
    if (block?.tabId !== currentTabId) return [];
    return [...new Set([block.askingTabId, ...block.tabs])].filter(block.open);
  }

  /** 막히거나 풀릴 때마다 부른다. 돌려준 함수가 구독을 끝낸다. */
  watch(listener: () => void): () => void {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  }

  private changed() {
    for (const listener of [...this.listeners]) listener();
  }
}
