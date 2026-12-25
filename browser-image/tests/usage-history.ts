// 지어낸 이용 내역 화면이다. 고정 띠, 매초 줄어드는 남은 시간, 몇 초마다 바뀌는 추천 글, 라벨에 덮인 조회 기간 라디오, 20건씩 늘어나는
// 더보기, 조회 뒤의 불러오는 막을 하나씩 켜고 끈다. 실제 회사 이름과 실제 내역은 넣지 않는다.

export interface UsageHistory {
  /** 제목 띠와 조회 조건 띠를 화면 위에 고정한다. */
  bars?: boolean;
  /** 화면 아래에도 고정 띠를 둔다. */
  bottomBar?: boolean;
  /** 로그인 남은 시간이 매초 줄어든다. 단추 이름에 들어 있다. */
  clock?: boolean;
  /** 추천 글을 바꾸는 간격(ms)이다. 글과 함께 링크가 생겼다 없어져 뒤 요소의 번호가 밀린다. */
  ticker?: number;
  /** 라디오 단추 위에 자기 라벨이 겹친다. */
  coveredRadio?: boolean;
  /** 조회와 더보기 뒤에 막이 뜨는 시간(ms)이다. */
  veil?: number;
  /** 막이 걷힐 때 더보기 단추를 새 요소로 다시 그린다. */
  redraw?: boolean;
  /** 전체 건수다. 20건씩 보인다. */
  total?: number;
  /** 처음부터 펼친 건수다. */
  shown?: number;
  /** 건마다 긴 메모를 붙인다. 500건이면 한 번에 읽는 글의 상한을 넘는다. */
  memo?: boolean;
}

/** 이용 내역 화면의 본문 HTML 이다. 누른 기간은 window.period, 조회 수는 window.queries 에 남는다. */
export function usageHistory({
  bars = false,
  bottomBar = false,
  clock = false,
  ticker = 0,
  coveredRadio = false,
  veil = 0,
  redraw = false,
  total = 500,
  shown = 20,
  memo = false,
}: UsageHistory = {}): string {
  const fixed = (edge: string) =>
    bars ? `position:sticky;${edge};z-index:10;background:#fff` : "";
  const radio = (value: string, name: string, checked = "") =>
    `<span class="term"><input type="radio" name="term" id="t${value}" value="${value}" ${checked} onchange="window.period=this.value"><label for="t${value}">${name}</label></span>`;
  return `<style>
    body{margin:0;font:16px sans-serif}
    .term{position:relative;display:inline-block;width:90px;height:36px}
    ${
      coveredRadio
        ? ".term input{position:absolute;inset:0;width:100%;height:100%;margin:0}.term label{position:absolute;inset:0;background:#eee;z-index:1}"
        : ""
    }
    li{height:64px;border-bottom:1px solid #ccc}
    #veil{position:fixed;inset:0;background:#0006;z-index:50}
  </style>
  <header style="${fixed("top:0")};height:80px"><h1 style="margin:0">이용 내역</h1>
    <button id="extend">로그인 연장 10:00</button> <span id="ad">추천 상품 가</span></header>
  <section style="height:300px">이번 달 안내</section>
  <section style="${fixed("top:80px")};height:120px">
    ${radio("1", "1개월", "checked")}${radio("3", "3개월")}${radio("12", "1년")}
    <button id="query">조회</button></section>
  <ul id="list" style="margin:0;padding:0"></ul>
  <div>이어지는 내역 <button id="more" style="height:40px;width:60%">더보기</button></div>
  <footer style="height:200px">안내 글</footer>
  ${bottomBar ? `<nav style="position:fixed;left:0;right:0;bottom:0;height:60px;background:#fff;z-index:10"><a href="/home">처음으로</a></nav>` : ""}
  <script>
    window.queries = 0;
    let count = 0;
    const add = (size) => {
      const rows = [];
      for (const end = Math.min(${total}, count + size); count < end; ) {
        count++;
        rows.push('<li><a href="/usage/' + count + '">지어낸 가게 ' + count + '</a> <span>' + count * 100 + '원</span>${memo ? " <span>승인 번호 없이 지어낸 메모와 이용한 곳의 안내를 함께 보이는 줄이다. 할부 없이 한 번에 냈다</span>" : ""} <button>상세</button></li>');
      }
      list.insertAdjacentHTML("beforeend", rows.join(""));
      const button = document.getElementById("more");
      button.hidden = count >= ${total};
      if (${redraw}) button.replaceWith(button.cloneNode(true));
    };
    const later = (work) => {
      if (!${veil}) return work();
      const cover = document.createElement("div");
      cover.id = "veil";
      cover.setAttribute("role", "status");
      cover.setAttribute("aria-label", "불러오는 중");
      document.body.append(cover);
      setTimeout(() => { cover.remove(); work(); }, ${veil});
    };
    add(${shown});
    document.addEventListener("click", (event) => {
      if (event.target.id === "more") later(() => add(20));
    });
    query.onclick = () => later(() => { window.queries++; });
    if (${clock}) {
      let left = 600;
      setInterval(() => {
        left--;
        extend.textContent = "로그인 연장 " + String(left / 60 | 0).padStart(2, "0") + ":" + String(left % 60).padStart(2, "0");
      }, 1000);
    }
    if (${ticker}) {
      let turn = 0;
      setInterval(() => {
        turn++;
        ad.innerHTML = turn % 2 ? '<a href="/ad/' + turn + '">추천 상품 ' + turn + '</a>' : "추천 상품 " + turn;
      }, ${ticker});
    }
  </script>`;
}
