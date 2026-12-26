// 넣은 비밀번호가 답에 남는지 보는 시험이 함께 쓰는 비밀번호와 화면, 답을 훑는 함수다.

/** 지어낸 비밀번호다. 모양마다 화면이나 서비스가 다르게 바꾼다. */
export const SHAPES = {
  글자만: "qzvxkwjygh",
  "대문자가 섞인 글자": "QzvXkWjYgH",
  숫자만: "9073618254",
  "전화번호가 든 것": "hzng01012345678!!",
  "메일 주소가 든 것": "qwzr.zsdf@zxcv.com#77zz",
  "카드번호가 든 것": "zzqx4111-1111-1111-1111kkvw",
  "기호가 든 것": `qz"v\\x/k?w&j<y%g'h`,
  "긴 것": "qzvxkwjygh".repeat(17),
};
const PIECE = 4;

export const attribute = (text: string) =>
  text.replace(/&/g, "&amp;").replace(/"/g, "&quot;").replace(/</g, "&lt;");
export const script = (text: string) =>
  JSON.stringify(text).replace(/</g, "\\u003c");

/** 글을 담을 수 있는 자리마다 비밀번호를 둔 화면이다. */
export function everywhere(password: string, before = "") {
  const v = attribute(before + password);
  const u = encodeURIComponent(password);
  return `<title>${v}</title><h1>${v}</h1><p id="d">${v}</p>
<fieldset><legend>${v}</legend><input aria-label="묶음 칸" value="가나"></fieldset>
<dl><dt>${v}</dt><dd><input aria-label="목록 칸" value="가나"></dd></dl>
<table><tr><th>${v}</th><td><input aria-label="표 칸" value="가나"></td></tr></table>
<input id="${v}" name="${v}" autocomplete="${v}" inputmode="${v}" type="${v}" placeholder="${v}" aria-describedby="d" value="${v}">
<label>${v}<input value="${v}"></label><textarea aria-label="메모">${v}</textarea>
<select aria-label="고르기" name="${v}"><option selected>${v}</option><option label="${v}">둘째</option></select>
<div role="${v}" class="${v}" id="둘레"><span>${v}</span><button id="b${v}" name="${v}" class="${v}">누르기</button><span>${v}</span></div>
<button>${v}</button><button aria-label="${v}">가</button><button title="${v}"></button><button role="${v}">역할</button>
<button aria-expanded="${v}" aria-haspopup="listbox">펼치기</button>
<button><img alt="${v}"></button><button><img src="/i/${v}.png"></button><button><img src="/i/${u}.png"></button>
<a href="/x/${u}?q=${u}#${u}">링크</a><a href="/y/${v}">${v}</a>
<form method="get" action="/f/${u}" target="${v}"><input type="search" name="${v}" aria-label="찾기"><button>찾기 단추</button></form>
<div contenteditable aria-label="${v}">${v}</div>`;
}

/** 번호와 그림처럼 사이트의 글이 담기지 않는 값이다. 서비스의 목록과 따로 모양으로 본다. */
const NUMBER =
  /^(?:(?:f\d+)?e\d+|r?[0-9a-f]{12,64}|[0-9A-F]{32}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}|\d{13}(?:\.\d+)?|data:image\/.*)$/s;

/** 답의 모든 글에서 비밀번호의 조각이 남은 자리다. */
export function left(answer: unknown, password: string): string[] {
  const pieces = Array.from({ length: password.length - PIECE + 1 }, (_, at) =>
    password.slice(at, at + PIECE).toLowerCase(),
  )
    // 사이트의 주소나 화면의 낱말과 겹치는 조각은 비밀번호에서 온 것인지 알 수 없다
    .filter((piece) => !/^\W+$|com|png/.test(piece));
  const found: string[] = [];
  const visit = (each: unknown, at: string): void => {
    if (typeof each === "string") {
      if (/^(?:[a-z]+:)?\["/.test(each) && /key|effect/.test(at))
        return visit(JSON.parse(each.slice(each.indexOf("["))), at);
      if (NUMBER.test(each)) return;
      let plain = each;
      try {
        plain = decodeURIComponent(each);
      } catch {}
      if (
        pieces.some((piece) =>
          [each, plain].some((text) => text.toLowerCase().includes(piece)),
        )
      )
        found.push(`${at}: ${each.slice(0, 90)}`);
    } else if (each && typeof each === "object")
      for (const [name, value] of Object.entries(each))
        visit(value, `${at}/${name}`);
  };
  visit(answer, "");
  return found;
}
