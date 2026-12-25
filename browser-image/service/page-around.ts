// 요소 둘레의 글로 같은 요소인지 대조할 재료를 만들고, 읽은 요소의 번호를 다음 읽기까지 기억한다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageAround = ({ command, parts, text, traits }) => {
  const { dom, visible, blockOf } = parts;
  const { clip, once } = text;
  const { kindOf, labelOf, reasonOf, roleOf } = traits;

  const sides = ["previousElementSibling", "nextElementSibling"];
  const beside = (node, side) => {
    let sibling = dom.get(node, side);
    while (sibling && !visible(sibling)) sibling = dom.get(sibling, side);
    return sibling;
  };
  const aroundOf = (el) => {
    // 바로 앞뒤의 글과 부모의 직접 텍스트만 쓴다. 상품 목록이나 페이지 본문의 갱신은 대상과 묶지 않는다.
    const neighbor = (node) => {
      const type = node && dom.type(node);
      if (type === Node.TEXT_NODE) return clip(node.textContent);
      return type === Node.ELEMENT_NODE && visible(node)
        ? clip(dom.text(node))
        : "";
    };
    const holder = dom.parent(el);
    const parentText = Array.from(holder ? dom.get(holder, "childNodes") : [])
      .filter((node) => node.nodeType === Node.TEXT_NODE)
      .map((node) => node.textContent)
      .join(" ");
    const nearby = [
      clip(parentText),
      neighbor(dom.get(el, "previousSibling")),
      neighbor(dom.get(el, "nextSibling")),
    ];
    // 펼침 단추 옆의 입력칸은 값 대신 이름표만 본다.
    if (!nearby.some(Boolean)) {
      for (const side of sides) {
        const field = beside(el, side);
        if (!field || !dom.matches(field, "input,select,textarea")) continue;
        const fieldKind = kindOf(field);
        if (fieldKind === "button") continue;
        const name = labelOf(field, fieldKind);
        if (name && !reasonOf(field, fieldKind, name))
          nearby.push(["field", side, name]);
      }
    }
    if (!nearby.some(Boolean))
      nearby.push(neighbor(holder && dom.previous(holder)));
    if (!nearby.some(Boolean)) return null;
    // 본문과 화면 하단에 같은 이름·주변 글의 단추가 반복될 수 있다. 동작을 담은 영역의 구조로 구별한다.
    const ancestors = [];
    for (
      let parent = dom.parent(el);
      parent && ancestors.length < 5;
      parent = dom.parent(parent)
    ) {
      ancestors.push([
        dom.tag(parent).toLowerCase(),
        clip(dom.id(parent)),
        clip(roleOf(parent)),
        clip(
          Array.from(dom.get(parent, "classList"))
            .filter(
              (name) =>
                !/(^|[-_])(active|inactive|visible|hidden|open|closed|selected|disabled|focused|expanded|collapsed|hover|loading)([-_]|$)/i.test(
                  name,
                ),
            )
            .sort()
            .join(" "),
        ),
      ]);
    }
    return { nearby, ancestors };
  };
  /** 읽은 요소의 번호를 다음 읽기까지 기억하고, 앞 읽기와 번호가 달라진 요소에 앞 번호를 적는다. */
  const trackRefs = (elements, nodes) => {
    // 번호가 밀려도 조작이 같은 요소인지 알 수 있게 읽을 때마다 요소를 기억한다. 화면 틀이 요소를 다른 항목에 다시 쓰기도 해 둘레 글도 함께 본다
    const MAX_AROUND = 200;
    const lengthOf = once((node) => dom.content(node).length);
    const textOf = once((node) => clip(dom.text(node)));
    const aroundText = (el) => {
      let around = "";
      for (
        let node = dom.parent(el), depth = 0;
        node && depth < 5 && lengthOf(node) <= MAX_AROUND;
        node = dom.parent(node), depth++
      )
        around += "\n" + textOf(node);
      return around;
    };
    const before = globalThis.fosSeen;
    globalThis.fosSeen = new WeakMap();
    elements.forEach((row, index) => {
      const el = nodes[index];
      const same = JSON.stringify([row.kind, row.label, aroundText(el)]);
      const last = before?.get(el);
      if (command?.acting && last?.same === same && last.ref !== row.ref)
        row.was = last.ref;
      globalThis.fosSeen.set(el, { ref: row.ref, same });
    });
  };
  /** 요소마다 지금 눌리는지와 눌리지 않는 까닭을 채운다. */
  const fillPressable = (elements, nodes) => {
    // 지금 눌리지 않는 요소도 목록에 남기고 까닭을 준다. 눌리는지는 사실만 알리고, 무엇을 먼저 열지는 모델이 고른다
    elements.forEach((row, index) => {
      const blocked = blockOf(nodes[index]);
      row.pressable = !blocked;
      // 끼워진 화면이면 바깥 문서에서 그 자리가 덮였는지 frames.ts 가 다시 본다
      if (command?.inner) row.at = parts.shownPoint(nodes[index]);
      if (blocked) row.blocked_by = blocked;
    });
  };

  return { sides, beside, aroundOf, trackRefs, fillPressable };
};
