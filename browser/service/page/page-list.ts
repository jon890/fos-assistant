// 번호를 매긴 요소를 상한 안에서 고른다. 되풀이 묶음, 떠 있는 단추와 입력 칸, 찾는 이름의 자리를 나눈다.
// 글자로 바뀌어 화면의 격리된 실행 공간에서 돈다. 바깥 모듈의 이름을 쓰지 않고 page-read.ts 가 넘긴 값만 쓴다.
export const pageList = ({
  command,
  limits,
  customAllowed,
  purchaseAssigned,
  reading,
  authentication,
  locked,
  parts,
  text,
  traits,
  cover,
  keys,
  secret,
  payment,
  press,
  around,
}) => {
  const { dom, visible } = parts;
  const { MAX_LABEL, cut, clip } = text;
  const {
    kindOf,
    labelOf,
    reasonOf,
    lockReasonOf,
    roleOf,
    toggleOf,
    checkedOf,
    controlOf,
  } = traits;
  const { floating } = cover;
  const { keypad } = keys;
  const { protectedTarget } = secret;
  const { confirms, paymentScreen } = payment;
  const { PURCHASE_HINT, reserved, freeOf, effectOf } = press;
  const { sides, beside, aroundOf } = around;

  const MAX_ELEMENTS = limits.MAX_ELEMENTS;
  const MAX_HUMAN_EXTRA = limits.MAX_HUMAN_EXTRA;
  const MAX_PAYMENT_EXTRA = limits.MAX_PAYMENT_EXTRA;
  // 서버가 받는 번호의 끝이다
  const MAX_REF = limits.MAX_REF;
  // 고르기 칸 하나와 한 화면에서 돌려줄 선택지 이름 수의 상한이다
  const MAX_OPTIONS = limits.MAX_OPTIONS;
  const MAX_ALL_OPTIONS = limits.MAX_ALL_OPTIONS;
  // 파일 칸 하나에서 돌려줄, 이미 고른 파일 이름 수의 상한이다
  const MAX_CHOSEN = 10;
  let optionCount = 0;
  const elements = [];
  const nodes = [];
  let more = false;
  let seen = 0;
  let payments = 0;
  let others = 0;

  // 기본 목록을 보존하면서 입력칸과 단추 세 쌍까지 다시 보여 준다.
  const MAX_RETAINED = 6;
  // 요소 수 상한 뒤에서 남길 떠 있는 단추, 떠 있는 입력 칸, 사이트가 띄운 코드 각각의 수다
  const MAX_FLOATING = 10;
  // 요소 수 상한 뒤에서 남길, 뜬 달력의 날짜 수다. 달력 하나를 모두 담는다. 날짜끼리 먼저 자리를 바꾸고, 모자라면 기존 버튼을 이 수까지만
  // 뺀다. 그 밖의 뜬 칸은 MAX_FLOATING 까지다
  const MAX_FLOATING_DAYS = 31;
  // 이름의 숫자와 자리 글자만 다른 단추가 이보다 많으면 되풀이 묶음으로 본다. 좌석, 날짜, 회차가 해당한다
  const MAX_ALIKE = 30;
  // 되풀이 묶음의 자리를 내어 상한 뒤에서 담는, 묶음 밖 단추와 링크의 수다
  const MAX_SPARE = 30;
  // 묶음이 목록 끝에 조금만 걸쳤을 때도 묶음 밖 단추에 남기는 자리다
  const MIN_SPARE = 10;
  const MAX_SPARE_SEEN = 300;
  const floats = [];
  // 팝업의 입력 칸과 사이트가 띄운 코드다. 칸이 많은 팝업에서도 코드와 단추의 자리를 쓰지 않게 따로 센다
  const floatFields = [];
  const codeFields = [];
  const customFloats = [];
  const customCount = { day: 0, field: 0 };
  const ordinary = !purchaseAssigned && !paymentScreen && !authentication;
  // 비서가 찾는 이름이다. 뒤의 읽기와 조작에서도 같은 요소가 목록에 남게 문서마다 기억한다. 글자 그대로 비교만 한다
  const find = clip(command?.find ?? globalThis.fosFind);
  if (reading) globalThis.fosFind = find;
  const MAX_FOUND = 30;
  const foundRows = [[], []];
  // 이름이 꼭 같으면 0, 이름에 들어 있으면 1 이다
  const matchOf = (label) => {
    if (!find) return -1;
    const [name, wanted] = [label.toLowerCase(), find.toLowerCase()];
    return name === wanted ? 0 : name.includes(wanted) ? 1 : -1;
  };
  const remembered = new Set(
    ordinary && reading ? globalThis.fosClickNames : [],
  );
  // 서비스가 이름이 같은 요소를 여럿 보고 보낸 조작은 그 이름을 상한 뒤에서도 찾아야 수가 맞는다
  if (ordinary && (command?.clickKey || command?.seen?.same > 1))
    remembered.add(command.label);
  // 첫 읽기 전에 목록이 길어질 수 있다. 이름표가 있는 읽기 전용 칸과 나란히 보이는 단추도 대조한다.
  const fields = new Map();
  if (ordinary && reading) {
    for (const field of document.querySelectorAll("input[readonly]")) {
      if (field.form || kindOf(field) !== "input" || !visible(field)) continue;
      const name = labelOf(field, "input");
      if (!name || reasonOf(field, "input", name)) continue;
      for (const side of sides) {
        const button = beside(field, side);
        if (
          !button ||
          !dom.matches(button, "button,[role=button]") ||
          dom.get(button, "form")
        )
          continue;
        const label = labelOf(button, "button");
        if (!label || label.length >= MAX_LABEL - 1) continue;
        fields.set(field, label);
        remembered.add(label);
        break;
      }
    }
  }
  const incomplete = new Set();
  const ordinaryRows = [];
  const groups = new Map();
  const alike = new Map();
  const spares = [];
  // 상한 뒤에서 되풀이 묶음을 지났는가와, 그 뒤로 모은 수다
  let passed = false;
  let gathered = 0;
  // 사람 몫을 다 담은 뒤에는 사이트가 띄운 코드만 찾는다
  let full = false;
  // "12" 와 "7", "H11" 과 "A3" 을 같은 꼴로 센다. 이름의 뜻은 보지 않는다
  const shapeOf = (kind, label) =>
    kind +
    " " +
    label.replace(
      /(?<![A-Za-z\d])[A-Za-z]?\d+|(?<![A-Za-z])[A-Za-z](?![A-Za-z])/g,
      "0",
    );
  const repeated = (row) =>
    (alike.get(shapeOf(row.kind, row.label)) ?? 0) > MAX_ALIKE;
  const listed = parts.listed();
  const hasCustom = parts.hasCustomControls();
  let candidates = listed;
  let baseCount = 0;
  if (hasCustom) {
    candidates = [];
    for (const el of listed) {
      candidates.push(el);
      if (!parts.customControl(el)) baseCount++;
      if (candidates.length > MAX_REF) break;
    }
  }
  const customLimit = Math.max(0, MAX_ELEMENTS - baseCount);
  let customSeen = 0;
  let baseSeen = 0;
  for (const el of candidates) {
    if (seen >= MAX_REF) {
      more = true;
      for (const name of groups.keys()) incomplete.add(name);
      break;
    }
    if (!remembered.size && !find && payments + others >= MAX_HUMAN_EXTRA) {
      more = true;
      full = true;
    }
    seen++;
    const kind = kindOf(el);
    const custom = hasCustom && parts.customControl(el);
    const names = custom ? parts.customNames(el) : null;
    if (custom && !customAllowed) continue;
    const past = custom
      ? ++customSeen > customLimit
      : ++baseSeen > MAX_ELEMENTS;
    const customLabel = custom ? clip(names[0]) : undefined;
    const popupKind = past && custom ? parts.popupKind(el) : null;
    const customPopup =
      popupKind &&
      customCount[popupKind] <
        (popupKind === "day" ? MAX_FLOATING_DAYS : MAX_FLOATING) &&
      floating(el);
    if (past && custom) {
      more = true;
      if (matchOf(customLabel) < 0 && !customPopup) {
        if (remembered.has(customLabel)) incomplete.add(customLabel);
        continue;
      }
    }
    const codeField =
      past &&
      kind === "input" &&
      codeFields.length < MAX_FLOATING &&
      parts.shownCode(el) !== "";
    if (full && !codeField) continue;
    // 상한 뒤에는 단추와 링크, 짝을 찾은 입력칸, 팝업의 입력 칸과 사이트가 띄운 코드만 본다.
    if (past) more = true;
    const popupField =
      codeField ||
      (past &&
        ["input", "select", "textarea"].includes(kind) &&
        floatFields.length < MAX_FLOATING &&
        !fields.has(el) &&
        floating(el));
    if (
      past &&
      kind !== "button" &&
      kind !== "link" &&
      !fields.has(el) &&
      !popupField &&
      !find
    )
      continue;
    const originalLabel = customLabel ?? labelOf(el, kind);
    const privateChoice = parts.privateChoice(el, originalLabel);
    const choiceNames = privateChoice
      ? parts.shownChoiceNames(el, originalLabel)
      : [];
    const label =
      privateChoice && !choiceNames.length ? "가린 선택지" : originalLabel;
    if (!custom && (kind === "button" || kind === "link")) {
      const shape = shapeOf(kind, label);
      alike.set(shape, (alike.get(shape) ?? 0) + 1);
    }
    // 결제 화면의 확정 단추와 보호하는 메뉴에 까닭 payment 를 붙인다. 값 이름은 앞 버전의 Control Plane 과 맞춘다
    const reason = keypad.has(el)
      ? "secret"
      : lockReasonOf(el, kind, label) || (confirms(el) ? "payment" : null);
    const candidate = kind === "button" && remembered.has(label);
    const match = past ? matchOf(label) : -1;
    const sought = match >= 0 && foundRows[match].length < MAX_FOUND;
    // 다 담지 못한 같은 이름을 유일한 후보로 보지 않게 한다
    if (match >= 0 && !sought) incomplete.add(label);
    if (
      past &&
      !sought &&
      kind !== "button" &&
      kind !== "link" &&
      !fields.has(el) &&
      !popupField
    )
      continue;
    const purchase =
      !reason &&
      !paymentScreen &&
      (kind === "button" || kind === "link") &&
      PURCHASE_HINT.test(label);
    const groupName = candidate ? label : fields.get(el);
    // 이름이 "인증번호" 라 사람 몫으로 표시하는 칸이어도 사이트가 띄운 코드면 담는다
    const afloat =
      past &&
      !sought &&
      (codeField ||
        // 뜬 창의 고르는 칸은 이름에 "구매" 가 들어도(예: "구매 옵션") 구매 버튼의 몫으로 보내지 않는다
        (!reason && customPopup) ||
        (!reason &&
          !purchase &&
          (popupField ||
            ((kind === "button" || kind === "link") &&
              !custom &&
              floats.length < MAX_FLOATING &&
              !repeated({ kind, label }) &&
              floating(el)))));
    if (past && custom && !sought && !afloat) continue;
    const retain =
      past && !sought && groupName && !reason && !purchase && !afloat;
    // 되풀이 묶음인지는 끝까지 세어야 안다. 묶음 하나가 자리를 다 쓰지 않게 넉넉히 모은 뒤 고른다
    const spare =
      past &&
      !sought &&
      !retain &&
      !afloat &&
      !reason &&
      !purchase &&
      !repeated({ kind, label }) &&
      gathered < MAX_SPARE + MAX_ALIKE &&
      spares.length < MAX_SPARE_SEEN;
    if (past && repeated({ kind, label })) {
      passed = true;
      gathered = 0;
    }
    if (retain) {
      if (!groups.has(groupName)) groups.set(groupName, []);
      if (groups.get(groupName).length >= MAX_RETAINED)
        incomplete.add(groupName);
      if (incomplete.has(groupName)) continue;
    }
    if (past && !sought && !retain && !afloat && !spare) {
      // 구매를 맡긴 탭이 긴 목록 뒤의 구매하기, 바로구매를 누를 수 있게 결제 단추 몫에서 자리를 나눠 쓴다
      if (!reason && !purchase) continue;
      const paymentCandidate = purchase || reason === "payment";
      if (
        paymentCandidate
          ? payments >= MAX_PAYMENT_EXTRA &&
            others >= MAX_HUMAN_EXTRA - MAX_PAYMENT_EXTRA
          : others >= MAX_HUMAN_EXTRA - MAX_PAYMENT_EXTRA
      ) {
        if (candidate) incomplete.add(label);
        continue;
      }
      if (paymentCandidate && payments < MAX_PAYMENT_EXTRA) payments++;
      else others++;
    }
    const row = { ref: "e" + seen, kind, label };
    // 끼워진 화면의 목록을 합칠 때 기존 요소에 자리를 먼저 준다. frames.ts 만 보고 응답에는 넣지 않는다
    if (custom && command?.inner) row.custom = true;
    if (kind === "button" || kind === "link") {
      const expanded = dom.attr(el, "aria-expanded")?.toLowerCase();
      if (expanded === "true" || expanded === "false")
        row.expanded = expanded === "true";
    }
    if (kind === "input")
      row.input_type = cut(
        parts.altered(
          el.getAttribute("type") || "",
          (el.getAttribute("type") || "text").toLowerCase(),
        ),
        20,
      );
    const file = parts.fileField(el);
    if (file) {
      row.file = {
        accept: cut(file.accept, 200),
        multiple: file.multiple,
        chosen: Array.from(file.files, ({ name }) => clip(name)).slice(
          0,
          MAX_CHOSEN,
        ),
      };
      if (file.disabled) row.disabled = true;
    }
    if (dom.get(el, "disabled")) row.disabled = true;
    if (dom.get(el, "readOnly")) row.readonly = true;
    // 스크립트 링크는 쓰기 전용 단추로 다룬다. 실행할 코드를 이동 주소로 보내지 않는다.
    const scriptLink = kind === "link" && el.protocol === "javascript:";
    if (kind === "link" && el.href && !scriptLink) row.href = String(el.href);
    if (reason) {
      row.human_only = true;
      row.reason = reason;
    }
    if (
      (purchaseAssigned ? !locked : !paymentScreen) &&
      !authentication &&
      !protectedTarget(el, true) &&
      !row.disabled &&
      !row.readonly &&
      dom.attr(el, "aria-disabled") !== "true" &&
      !reason &&
      (purchaseAssigned ||
        (!reserved.test(label) && !reserved.test(clip(dom.text(el))))) &&
      !(kind === "editor" && parts.secretName(label))
    )
      row.delegatable = true;
    if (privateChoice) {
      delete row.delegatable;
      delete row.disabled;
      delete row.readonly;
      // 고른 쪽만 펼침 값이 달라지는 사이트가 있다
      delete row.expanded;
      row.value_withheld = true;
      row.human_only = true;
      delete row.href;
    }
    if (toggleOf(el)) {
      row.toggle = true;
      // 라디오 단추는 다시 눌러도 꺼지지 않는다. 고르기로 다룬다
      if (controlOf(el).type === "radio" || roleOf(el) === "radio")
        row.radio = true;
      const checked = checkedOf(el);
      if (row.radio && parts.identityFilled()) row.value_withheld = true;
      else if (checked !== null && !privateChoice) row.checked = checked;
    }
    if (kind === "select" && privateChoice && choiceNames.length)
      row.options = choiceNames;
    if (kind === "select" && !privateChoice) {
      const chosen =
        el.selectedIndex >= 0 ? el.options[el.selectedIndex] : null;
      if (parts.identityFilled()) row.value_withheld = true;
      else if (chosen) row.selected = clip(chosen.label || chosen.text);
      const names = [];
      for (const option of el.options) {
        // 꺼진 선택지와 꺼진 묶음(optgroup) 안의 선택지는 사람이 고를 수 없어 돌려주지 않는다
        if (option.matches(":disabled")) continue;
        if (names.length >= MAX_OPTIONS || optionCount >= MAX_ALL_OPTIONS) {
          row.options_truncated = true;
          break;
        }
        names.push(clip(option.label || option.text));
        optionCount++;
      }
      row.options = names;
    }
    if (!custom && freeOf(el, kind, row)) row.free_click = true;
    if (!privateChoice) row.effect = effectOf(el, row);
    if (
      !privateChoice &&
      kind === "button" &&
      label &&
      label.length < MAX_LABEL - 1 &&
      !reason &&
      !row.disabled &&
      dom.attr(el, "aria-disabled") !== "true" &&
      !row.toggle &&
      !dom.get(el, "form") &&
      !purchaseAssigned &&
      !authentication &&
      !paymentScreen
    ) {
      const around = aroundOf(el);
      if (around) {
        row.click_key = JSON.stringify([
          clip(roleOf(el)) || kind,
          dom.tag(el).toLowerCase(),
          dom.get(el, "type") ?? "",
          around.nearby,
          around.ancestors,
          row.effect,
        ]);
      }
    }
    if (sought) {
      foundRows[match].push({ row, el });
      continue;
    }
    if (afloat && customPopup) {
      customCount[popupKind]++;
      customFloats.push({ row, el });
      continue;
    }
    if (afloat) {
      (codeField ? codeFields : popupField ? floatFields : floats).push({
        row,
        el,
      });
      continue;
    }
    if (spare) {
      spares.push({ row, el, passed });
      gathered++;
      continue;
    }
    if (retain) {
      if (candidate && !row.click_key) incomplete.add(groupName);
      groups.get(groupName).push({ row, el });
      continue;
    }
    if (!past && !fields.has(el) && !reason && !purchase)
      ordinaryRows.push(elements.length);
    elements.push(row);
    nodes.push(el);
  }
  // 이름이 같은 후보는 한꺼번에 담는다. 일부만 남으면 다른 단추를 유일한 후보로 오인한다.
  const replaceable = ordinaryRows.filter((index) => {
    const { kind, label } = elements[index];
    // 상한 안에 이미 있는 팝업 단추를 상한 뒤의 팝업 단추에 내주지 않는다. 팝업 안의 좌석처럼 되풀이되는 묶음은 자리를 낸다
    if (
      floats.length +
        floatFields.length +
        codeFields.length +
        customFloats.length &&
      !repeated(elements[index]) &&
      floating(nodes[index])
    )
      return false;
    if (matchOf(label) >= 0) return false;
    return (
      kind !== "button" ||
      // 앞에서 본 날짜도 새로 뜬 달력의 날짜에 자리를 내준다
      (hasCustom && parts.customControl(nodes[index])) ||
      !remembered.has(label) ||
      incomplete.has(label) ||
      repeated(elements[index])
    );
  });
  // 되풀이 묶음이 있으면 그 뒤쪽부터 자리를 낸다
  const crowd = replaceable.filter((index) => repeated(elements[index]));
  const removable = [
    ...replaceable.filter(
      (index) =>
        !parts.customControl(nodes[index]) && !repeated(elements[index]),
    ),
    ...crowd.filter((index) => !parts.customControl(nodes[index])),
    ...replaceable.filter((index) => parts.customControl(nodes[index])),
  ];
  // 찾은 요소를 먼저 담는다. 사람 몫과 결제, 비밀 칸의 표시는 다른 요소와 같다
  const sought = foundRows
    .flat()
    .slice(0, Math.min(MAX_FOUND, replaceable.length));
  for (const { row } of foundRows.flat().slice(sought.length))
    incomplete.add(row.label);
  const free = replaceable.length - sought.length;
  const retained = [];
  const paired = new Set(fields.values());
  // 먼저 보였던 메뉴가 한도를 다 쓰기 전에 입력칸과 그 단추부터 담는다.
  for (const name of new Set([...paired, ...groups.keys()])) {
    const group = groups.get(name);
    if (!group) continue;
    // 되풀이 묶음의 단추가 앞에서 본 이름이라는 까닭으로 묶음 밖 단추의 자리를 쓰지 않게 한다
    if (!paired.has(name) && group.some(({ row }) => repeated(row)))
      incomplete.add(name);
    if (retained.length + group.length > Math.min(MAX_RETAINED, free))
      incomplete.add(name);
    if (!incomplete.has(name)) retained.push(...group);
  }
  retained.push(
    ...[...codeFields, ...floatFields, ...floats].slice(
      0,
      Math.max(0, free - retained.length),
    ),
  );
  // 묶음도 절반은 남긴다. 되풀이 묶음이 없으면 상한 뒤의 일반 단추에 자리를 내지 않는다
  if (crowd.length || passed) {
    const room = Math.max(
      Math.floor(crowd.length / 2) - retained.length - sought.length,
      Math.min(MIN_SPARE, free - retained.length),
      0,
    );
    // 묶음 바로 뒤의 단추가 그 묶음에서 고른 것을 이어 가는 단추인 일이 많아 먼저 담는다
    const outside = spares.filter(({ row }) => !repeated(row));
    retained.push(
      ...[
        ...outside.filter((each) => each.passed),
        ...outside.filter((each) => !each.passed),
      ].slice(0, Math.min(MAX_SPARE, room)),
    );
  }
  // 기존 팝업 단추와 묶음 밖 단추의 자리를 먼저 정한 뒤 새 선택 칸을 담는다.
  retained.push(...customFloats.slice(0, Math.max(0, free - retained.length)));
  retained.push(...sought);
  // 사람 몫과 구매 준비 요소를 그대로 두고 일반 목록의 뒤쪽부터 자리를 낸다.
  retained.sort(
    (a, b) => Number(a.row.ref.slice(1)) - Number(b.row.ref.slice(1)),
  );
  if (retained.length) {
    const removed = new Set(removable.slice(-retained.length));
    for (const index of removed) {
      const row = elements[index];
      // 같은 이름의 단추 일부를 뺐으면 남은 것을 유일한 후보로 보지 않게 한다
      if (row.kind === "button" && remembered.has(row.label))
        incomplete.add(row.label);
    }
    const listed = elements.map((row, index) => ({ row, el: nodes[index] }));
    const next = [
      ...listed
        .slice(0, MAX_ELEMENTS)
        .filter((_, index) => !removed.has(index)),
      ...retained,
      ...listed.slice(MAX_ELEMENTS),
    ];
    elements.splice(0, elements.length, ...next.map(({ row }) => row));
    nodes.splice(0, nodes.length, ...next.map(({ el }) => el));
  }
  if (reading) {
    // 대조할 수 없어 키를 빼더라도 다음 읽기에서 같은 이름의 범위 밖 후보를 계속 센다.
    globalThis.fosClickNames = elements
      .filter((row) => row.click_key)
      .map((row) => row.label);
  }
  for (const row of elements) {
    if (row.kind === "button" && incomplete.has(row.label))
      delete row.click_key;
  }

  return { elements, nodes, incomplete, more, find };
};
