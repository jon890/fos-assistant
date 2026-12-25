// 명령이 가리킨 요소를 찾아 조작 직전에 다시 대조하고, 맞을 때만 다룬다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageCommand = ({
  command,
  authentication,
  parts,
  text,
  traits,
  cover,
  secret,
  payment,
  list,
}) => {
  const { dom, selector, above, holds, topAt } = parts;
  const { cut, clip } = text;
  const { formAction, searchInput, roleOf } = traits;
  const { coverOf, areaOf } = cover;
  const { protectedTarget } = secret;
  const { paymentScreen } = payment;
  const { elements, nodes, incomplete } = list;

  // 가려져 누르지 못했을 때 알리는, 덮은 요소 위의 단추 수다
  const MAX_COVERING = 20;
  const run = () => {
    let index = elements.findIndex((row) => row.ref === command.ref);
    const sameName = (row) =>
      row?.kind === command.kind && row?.label === command.label;
    const matchesClick = (row) =>
      sameName(row) && row?.click_key === command.clickKey;
    // 무엇이 덮었는지 묻는 것은 누르지 않으므로 이름이 하나뿐이면 번호가 밀려도 찾는다. 찾지 못하면 가려진 것을 화면이 바뀐 것으로 잘못
    // 알린다
    const byName = command.op === "cover" && command.seen?.same === 1;
    const requireClickKey =
      !byName &&
      command.clickKey !== undefined &&
      (command.requireClickKey || !sameName(elements[index]));
    if (requireClickKey && !matchesClick(elements[index])) {
      const matches = elements
        .map((row, i) => ({ row, i }))
        .filter(({ row }) => matchesClick(row));
      index = matches.length === 1 ? matches[0].i : -1;
    }
    // 펼치기 요소는 읽는 사이 번호가 밀려도 이름이 같은 요소 가운데 같은 차례의 것을 다룬다. 수와 펼침 값은 아래에서 다시 본다
    if (command.expander) {
      const matches = elements
        .map((each, i) => ({ each, i }))
        .filter(({ each }) => sameName(each));
      index = matches[command.expander.ordinal]?.i ?? -1;
    }
    if (byName && !sameName(elements[index]))
      index = elements.findIndex(sameName);
    const row = elements[index];
    const el = nodes[index];
    const intent = ["locate", "cover"].includes(command.op)
      ? command.intent
      : command.op;
    // 서비스의 조작은 방금 본 문서와 켜짐 상태, 종류와 이름이 같은 요소의 수(seen)를 함께 보낸다. 기다리는 사이 문서가
    // 바뀌어 번호와 이름이 같은 다른 요소가 생겨도 그 요소를 다루지 않는다
    const seen = command.seen;
    const stateOf = (each) =>
      each.toggle === true && each.kind !== "select"
        ? typeof each.checked === "boolean"
          ? each.checked
          : "unknown"
        : "";
    // 결제 묶음 전용 요청도 비밀 양식과 키패드를 건드리지 않는다. 팝업 거절로 양식을 제출하지 않는다.
    // 확정은 결제 화면 안에서 판단이 고른 단추다. 이름은 보지 않고 비밀 칸과 키패드, 다른 까닭의 사람 몫만 뺀다
    const confirm = command.effect === "payment-confirm";
    const paymentClick =
      (confirm || command.effect === "payment-dismiss") &&
      command.op === "locate" &&
      intent === "click" &&
      seen &&
      command.payment?.url === location.href &&
      location.protocol === "https:" &&
      row?.kind === "button" &&
      !row.toggle &&
      !dom.matches(el, "a[href]") &&
      command.payment.human === !!row.human_only &&
      (confirm
        ? row.reason === "payment" || (paymentScreen && !row.human_only)
        : !row.human_only &&
          (!dom.get(el, "form") || dom.get(el, "type") === "button")) &&
      !protectedTarget(el, confirm);
    const moved =
      !!seen &&
      !!row &&
      (String(performance.timeOrigin) !== seen.document ||
        stateOf(row) !== seen.state ||
        elements.filter(
          (each) => each.kind === row.kind && each.label === row.label,
        ).length !== seen.same);
    if (
      !row ||
      moved ||
      (command.expander && row.expanded !== command.expander.expanded) ||
      (command.url !== undefined &&
        (command.url !== location.href || paymentScreen || authentication)) ||
      (requireClickKey &&
        (incomplete.has(command.label) ||
          row.click_key !== command.clickKey)) ||
      row.kind !== command.kind ||
      row.label !== command.label ||
      (command.effect === "delegated"
        ? !row.delegatable
        : !paymentClick &&
          (row.human_only ||
            row.effect === "locked" ||
            (command.effect !== undefined &&
              command.effect !== "write" &&
              command.effect !== row.effect))) ||
      row.disabled ||
      // 넓힌 범위(wide)의 누르기는 free_click 이 아니어도 넓힌 누르기 종류가 그대로면 누른다
      (command.free &&
        !row.free_click &&
        !(command.wide === true && !!row.click_kind)) ||
      (intent === "focus" &&
        (row.readonly ||
          (row.kind === "editor" && !dom.get(el, "isContentEditable")))) ||
      (intent === "paragraph" && row.kind !== "editor")
    ) {
      // why 는 서비스 로그에만 쓰는 고정 낱말이다. 화면 글을 넣지 않는다
      const why = !row
        ? "missing"
        : moved
          ? "moved"
          : row.kind !== command.kind || row.label !== command.label
            ? "name"
            : requireClickKey && row.click_key !== command.clickKey
              ? "click_key"
              : row.human_only
                ? "human_only"
                : row.disabled
                  ? "disabled"
                  : "rule";
      return { ok: false, url: location.href, why };
    }
    if (command.op === "safe") {
      if (!command.effect || command.effect !== row.effect)
        return { ok: false };
      if (
        row.effect.startsWith("query:") ||
        row.effect.startsWith("quantity:")
      ) {
        if (typeof command.text !== "string" || /[\r\n]/.test(command.text))
          return { ok: false };
        el.value = command.text;
        return { ok: el.value === command.text };
      }
      if (/^details:/.test(row.effect)) {
        const details = dom.parent(el);
        details.open = !details.open;
        return { ok: true };
      }
      if (row.effect.startsWith("search:")) {
        const input = searchInput(el.form);
        if (!input || !input.value) return { ok: false };
        const url = new URL(formAction(el.form));
        url.search = new URLSearchParams([
          [input.name, input.value],
        ]).toString();
        return { ok: true, destination: url.href };
      }
      return { ok: false };
    }
    const center = () =>
      dom.scroll(el, {
        block: "center",
        inline: "center",
        behavior: "instant",
      });
    // 대상을 덮은 자기 이름표다. 꾸민 라디오와 체크 칸은 이름표가 그 위를 덮는다
    const ownLabel = () => {
      const hit = dom.matches(el, "input[type=radio],input[type=checkbox]")
        ? topAt(el)
        : null;
      const label = hit && !holds(el, hit) && parts.near(hit, "label");
      return label && label.control === el ? label : null;
    };
    if (command.op === "locate") {
      if (!command.aim) return { ok: true, el, url: location.href };
      // Playwright 는 다시 시도할 때만 화면을 옮긴다. 읽기가 느린 화면에서는 그 전에 마감이 되므로 고정 띠에 가린 요소를 먼저 옮긴다
      const top = topAt(el);
      if (!top || !holds(el, top)) center();
      const label = ownLabel();
      // 이름표 안에 약관 링크 같은 다른 조작 요소가 있으면 그것이 눌릴 수 있어 이름표를 누르지 않는다
      const safe =
        label &&
        Array.from(dom.all(label, selector + ",[onclick]")).every(
          (inner) => inner === el,
        );
      return { ok: true, el: safe ? label : el, url: location.href };
    }
    if (command.op === "cover") {
      // 가려져 누르지 못한 뒤에만 묻는다. 무엇이 덮었는지와 그 위에서 지금 누를 수 있는 단추를 돌려준다. 어느 것이 닫기인지는 정하지 않는다
      center();
      const hit = topAt(el);
      const root = coverOf(el);
      if (!root) {
        // 이름표 안의 링크는 덮은 것을 닫는 단추가 아니라 알리지 않는다
        const label = ownLabel();
        return {
          ok: true,
          cover: label && {
            role: "label",
            name: clip(dom.text(label)),
            elements: [],
          },
        };
      }
      const area = areaOf(hit, root);
      // 팝업 안에서 굴려야 보이는 단추인가
      const scrolled = (node) => {
        const box = dom.box(node);
        const y = box.top + box.height / 2;
        for (
          let outer = above(node);
          outer && holds(root, outer);
          outer = above(outer)
        ) {
          const view = dom.box(outer);
          if (
            /auto|scroll/.test(getComputedStyle(outer).overflowY) &&
            (y < view.top || y > view.bottom)
          )
            return true;
        }
        return false;
      };
      const pressable = (row, node) => {
        if (
          (row.kind !== "button" && row.kind !== "link") ||
          node === el ||
          row.human_only ||
          row.disabled ||
          dom.attr(node, "aria-disabled") === "true" ||
          row.effect === "locked"
        )
          return false;
        const inside = holds(root, node);
        const top = topAt(node);
        if (!top || !holds(node, top)) return inside && scrolled(node);
        const box = dom.box(node);
        const x = box.left + box.width / 2;
        const y = box.top + box.height / 2;
        // 어두운 배경과 팝업 상자가 형제로 나뉜 화면이 있어, 덮은 자리 위에 떠 있는 단추도 함께 본다
        return (
          inside ||
          (x >= area.left &&
            x <= area.right &&
            y >= area.top &&
            y <= area.bottom)
        );
      };
      const labelled = (dom.attr(root, "aria-labelledby") || "")
        .split(/\s+/)
        .map((id) => id && document.getElementById(id))
        .map((named) => named && dom.text(named))
        .filter(Boolean)
        .join(" ");
      return {
        ok: true,
        cover: {
          role: cut(roleOf(root) || dom.tag(root).toLowerCase(), 20),
          name: clip(
            dom.attr(root, "aria-label") ||
              labelled ||
              dom.attr(root, "title") ||
              dom.text(root),
          ),
          elements: elements
            .filter((row, i) => pressable(row, nodes[i]))
            .slice(0, MAX_COVERING),
        },
      };
    }
    if (command.op === "paragraph") {
      // 편집기에 문단 나눔 하나를 넣는다. 키 사건 없이 문단 나눔 입력 사건(insertParagraph)만 가므로 Enter 로 보내는 편집기도 보내지 않는다.
      // 앞 조각이 편집기에 남아 있지 않으면(보내기로 다룬 편집기가 글을 비웠다) 나누지 않는다
      // 나눈 직후에도 같은 확인을 해, 문단 나눔을 보내기로 다룬 편집기면 다음 조각을 넣지 않는다
      const kept = () =>
        dom.get(el, "isConnected") &&
        dom.get(el, "isContentEditable") &&
        dom.contains(el, document.activeElement) &&
        (!command.after || (dom.text(el) || "").includes(command.after));
      if (!kept() || !document.execCommand("insertParagraph") || !kept())
        return { ok: false, cleared: true, url: location.href };
      return { ok: true, url: location.href };
    }
    dom.scroll(el, { block: "center", inline: "nearest" });
    if (command.op === "select") {
      // 이름이 같은 선택지가 하나일 때만 고른다. 격리된 실행 공간에서 값을 넣으므로 화면 틀이 감싼 값 추적이 바뀐 값을 알아챈다
      const matched =
        row.kind === "select"
          ? Array.from(el.options).filter(
              (option) =>
                !option.matches(":disabled") &&
                clip(option.label || option.text) === command.option,
            )
          : [];
      if (matched.length !== 1) return { ok: false, url: location.href };
      // 값이 같은 다른 선택지가 있어도 이름으로 찾은 그 선택지를 고른다
      el.selectedIndex = matched[0].index;
      if (
        !command.effect ||
        command.effect === "write" ||
        command.effect === "delegated"
      ) {
        el.dispatchEvent(new Event("input", { bubbles: true }));
        el.dispatchEvent(new Event("change", { bubbles: true }));
      }
      return {
        ok: el.selectedIndex === matched[0].index && matched[0].selected,
        url: location.href,
      };
    }
    if (command.op === "click") {
      dom.get(el, "click").call(el);
      return { ok: true, url: location.href };
    }
    dom.get(el, "focus").call(el);
    if (row.kind === "editor") {
      const range = document.createRange();
      range.selectNodeContents(el);
      const selection = getSelection();
      selection.removeAllRanges();
      selection.addRange(range);
    } else if (typeof dom.get(el, "select") === "function") {
      el.select();
    }
    return { ok: document.activeElement === el, url: location.href };
  };

  return run();
};
