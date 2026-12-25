// 승인한 결제를 제출하는 순간의 화면을 기억하고, 그 뒤 새로 뜬 확인 단추에 표시한다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageSubmitted = ({ parts }) => {
  const { dom, visible, topAt } = parts;

  // 결제 단추와 확인 단추의 이름을 견줄 꼴이다. 빈칸과 기호만 뺀다. 이름표와 보이는 글이 다를 수 있어 모두 준다
  const pressNames = (el, label = "") =>
    [
      label,
      dom.attr(el, "aria-label"),
      dom.attr(el, "title"),
      dom.text(el),
      dom.tag(el) === "INPUT" ? el.value : "",
      // 그림 단추는 안의 alt 나 svg 제목에만 "다시 결제" 를 적기도 한다
      ...[...dom.all(el, "[alt], [aria-label], [title], title")].map((part) =>
        dom.tag(part).toLowerCase() === "title"
          ? dom.content(part)
          : [
              dom.attr(part, "alt"),
              dom.attr(part, "aria-label"),
              dom.attr(part, "title"),
            ]
              .filter(Boolean)
              .join(" "),
      ),
      ...(dom.attr(el, "aria-labelledby") ?? "")
        .split(/\s+/)
        .filter(Boolean)
        .map((id) => {
          const named = document.getElementById(id);
          return named && dom.content(named);
        }),
    ]
      .map((name) =>
        String(name ?? "")
          .normalize("NFKC")
          .toLowerCase()
          .replace(/[^\p{L}\p{N}]/gu, ""),
      )
      .filter(Boolean);
  const mark = (elements, nodes) => {
    if (!globalThis.__fosSubmitted) return;
    // 제출한 뒤 새로 뜬 대화 상자의 확인에만 표시한다. 놓치면 사람이 누르지만 잘못 표시하면 두 번 결제되므로 확실한 것만 받는다.
    // 제출한 단추의 노드가 그대로 남아 있고 그때 없던 것이 그 단추를 덮었어야 한다. 화면을 다시 그리거나 새로 고쳤으면 표시하지 않는다
    const { button, names, shown } = globalThis.__fosSubmitted;
    const hit =
      dom.get(button, "isConnected") && visible(button) ? topAt(button) : null;
    const covered = hit && !shown.has(hit) && !dom.contains(button, hit);
    // 하단 고정 막대와 주문서를 다시 그린 층은 대화 상자로 보지 않는다. 화면 가장자리에 붙었거나 화면을 거의 채우면 구별할 수 없다
    const floating = (dialog) => {
      const box = dom.box(dialog);
      const middle = (box.top + box.height / 2) / innerHeight;
      return (
        box.top > 2 &&
        box.bottom < innerHeight - 2 &&
        middle > 0.25 &&
        middle < 0.75 &&
        (box.width < innerWidth * 0.9 || box.height < innerHeight * 0.6)
      );
    };
    // 결제나 주문, 재시도를 뜻하는 이름은 끝이 없어 막을 이름을 세지 않고, 뜻이 확인뿐인 이름만 받는다
    const plain = ["확인", "예", "네", "동의", "계속", "ok", "yes"];
    elements.forEach((row, index) => {
      const el = nodes[index];
      if (!covered || shown.has(el) || dom.root(el) !== document) return;
      const dialog = dom.closest(
        el,
        "dialog, [role=dialog], [role=alertdialog]",
      );
      if (
        !dialog ||
        shown.has(dialog) ||
        !(
          dom.matches(dialog, "dialog:modal") ||
          (dom.matches(dialog, "[role=dialog], [role=alertdialog]") &&
            dom.attr(dialog, "aria-modal") === "true")
        ) ||
        !floating(dialog)
      )
        return;
      const outer = dom.box(dialog);
      const box = dom.box(el);
      if (
        box.left < outer.left ||
        box.right > outer.right ||
        box.top < outer.top ||
        box.bottom > outer.bottom ||
        !dom.contains(el, topAt(el))
      )
        return;
      // 제출한 단추의 이름도 "확인" 이었으면 다시 그린 그 단추일 수 있다
      const own = pressNames(el, row.label);
      if (
        !own.length ||
        own.some((name) => !plain.includes(name) || names.includes(name))
      )
        return;
      row.follows_submit = true;
    });
  };
  const remember = (el, label) => {
    // 제출하는 순간 보이던 것을 노드로 기억한다. 격리된 공간의 값이라 사이트가 보거나 바꾸지 못하고 문서가 바뀌면 사라진다
    const shown = new WeakSet();
    const keep = () => {
      for (const node of document.querySelectorAll("*"))
        if (visible(node)) shown.add(node);
    };
    keep();
    // 단추가 누를 수 있게 되기를 기다리는 사이 나타난 것도 더한다. 사이트의 처리보다 먼저 돈다
    addEventListener("pointerdown", keep, { capture: true, once: true });
    globalThis.__fosSubmitted = {
      button: el,
      names: pressNames(el, label),
      shown,
    };
  };

  return { mark, remember };
};
