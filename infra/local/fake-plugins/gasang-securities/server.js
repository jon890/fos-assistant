// 로컬 확인용 가짜 시세다. 증권 계좌에 연결하지 않고 data.json 의 지어낸 기업과 섹터만 답한다. 계좌와 주문 도구는 없다.
// 도구 이름과 설명은 토스증권 플러그인의 시세 도구와 같다. 모델이 실제 연결에서와 같은 설명을 보게 하려는 것이다.
import { readFileSync } from "node:fs";
import { serve } from "../stdio.js";

const read = (name) =>
  JSON.parse(readFileSync(new URL(name, import.meta.url), "utf-8"));
const { asOf, sectors } = read("./data.json");

const text = (description) => ({ type: "string", description });
const COUNTRY = text("KR 또는 US");
const SECTOR = {
  properties: { sectorId: text("섹터 id"), marketCountry: COUNTRY },
  required: ["sectorId", "marketCountry"],
};
const INPUTS = {
  get_quotes: {
    properties: { symbols: text("쉼표로 구분한 종목 코드") },
    required: ["symbols"],
  },
  get_candles: {
    properties: {
      symbol: text("종목 코드"),
      interval: text("1m 또는 1d"),
      count: { type: "integer" },
      before: text("ISO 8601 시각"),
    },
    required: ["symbol", "interval"],
  },
  get_sector_rankings: {
    properties: {
      type: text("TOP_GAINERS 또는 MARKET_TRADING_AMOUNT"),
      marketCountry: COUNTRY,
      duration: text("1d, 1w, 1mo, 3mo, 6mo, 1y"),
    },
    required: ["type", "marketCountry", "duration"],
  },
  get_sector: SECTOR,
  get_sector_stocks: SECTOR,
};

const DAY = 86_400_000;
const TRADING_DAYS = 64;
const stocks = sectors.flatMap((sector) => sector.stocks);

function readable(symbol) {
  const stock = stocks.find((item) => item.symbol === symbol);
  if (!stock) throw { code: "INVALID_INPUT", message: "없는 종목입니다." };
  if (stock.unavailable)
    throw {
      code: "UNAVAILABLE",
      message: "지금은 이 종목의 시세를 읽을 수 없습니다.",
    };
  return stock;
}

function sector(id) {
  const found = sectors.find((item) => item.sectorId === id);
  if (!found) throw { code: "INVALID_INPUT", message: "없는 섹터입니다." };
  return found;
}

/**
 * 석 달 전 값에서 마지막 종가까지 움직인 일봉이다. 최신순이다. 부를 때마다 같다.
 * 봉이 모두 똑같으면 답이 시세를 의심하고 다른 출처를 웹에서 찾는다. 처음과 마지막 종가는 흔들지 않아 등락률은 그대로다.
 */
function candles({ close, change3mo }) {
  const start = close / (1 + change3mo);
  const days = [];
  for (let at = Date.parse(asOf); days.length < TRADING_DAYS; at -= DAY)
    if (![0, 6].includes(new Date(at).getUTCDay()))
      days.push(new Date(at).toISOString().slice(0, 10));
  return days.map((day, index) => {
    const ratio = 1 - index / (TRADING_DAYS - 1);
    const inner = index > 0 && index < TRADING_DAYS - 1;
    const sway = inner ? Math.sin(index * 2.3) * 0.018 : 0;
    const price = (start + (close - start) * ratio) * (1 + sway);
    const open = price * (1 + Math.cos(index * 1.7) * 0.011);
    const at = (value) => String(Math.round(value));
    return {
      timestamp: `${day}T00:00:00+09:00`,
      openPrice: at(open),
      highPrice: at(Math.max(open, price) * 1.006),
      lowPrice: at(Math.min(open, price) * 0.994),
      closePrice: at(price),
      volume: at(100_000 * (1 + Math.sin(index * 3.1) * 0.35)),
    };
  });
}

serve(
  "gasang-securities",
  {
    get_quotes: ({ symbols }) => ({
      quotes: symbols.split(",").map((symbol) => {
        const { name, close } = readable(symbol.trim());
        return { symbol: symbol.trim(), name, price: String(close), asOf };
      }),
    }),
    get_candles: ({ symbol, count = 100 }) => ({
      result: {
        candles: candles(readable(symbol)).slice(0, count),
        nextBefore: null,
      },
    }),
    get_sector_rankings: ({ duration }) => ({
      asOf,
      result: {
        rankings: sectors
          .map(({ sectorId, name, changeRates }) => ({
            sectorId,
            name,
            changeRate: changeRates[duration] ?? null,
          }))
          .sort((a, b) => b.changeRate - a.changeRate),
      },
    }),
    get_sector: ({ sectorId }) => {
      const { stocks: _stocks, changeRates, ...info } = sector(sectorId);
      return { asOf, result: { ...info, performance: { changeRates } } };
    },
    get_sector_stocks: ({ sectorId }) => ({
      asOf,
      result: {
        stocks: sector(sectorId).stocks.map(({ symbol, name }) => ({
          symbol,
          name,
          marketCap: null,
          currency: "KRW",
        })),
      },
    }),
  },
  INPUTS,
  read("./assistant.json").tools,
);
