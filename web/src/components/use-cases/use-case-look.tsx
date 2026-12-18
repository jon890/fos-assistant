import {
  ChartLine,
  CloudSun,
  FileText,
  History,
  HeartPulse,
  IdCard,
  Inbox,
  LayoutGrid,
  Mail,
  MapIcon,
  Newspaper,
  PenLine,
  Plane,
  Reply,
  Scale,
  Shapes,
  ShoppingBag,
  ShoppingCart,
  Sparkles,
  Sun,
  TrendingUp,
  Utensils,
  Wallet,
  WandSparkles,
  type LucideIcon,
} from "lucide-react";
import {
  ALL_CATEGORIES,
  categoryOf,
  categoryOfName,
  iconOf,
  type CategoryFilter,
  type UseCaseCard,
  type UseCaseCategory,
  type UseCaseIcon,
} from "@/lib/use-cases";
import { cn } from "cn";

/**
 * 사용 사례의 범주 색과 아이콘이다(single-chat-ui spec DECISION55). 이름 목록은 `lib/use-cases.ts` 가 갖고, 이 파일은 이름마다 그릴 것만
 * 갖는다. 표의 열쇠가 그 목록의 타입이라 이름을 더하고 여기를 빠뜨리면 타입 검사가 막는다.
 */

const CARD_ICONS: Record<UseCaseIcon, LucideIcon> = {
  "chart-line": ChartLine,
  "cloud-sun": CloudSun,
  "file-text": FileText,
  inbox: Inbox,
  map: MapIcon,
  newspaper: Newspaper,
  "pen-line": PenLine,
  reply: Reply,
  scale: Scale,
  "shopping-cart": ShoppingCart,
  "trending-up": TrendingUp,
  utensils: Utensils,
  "wand-sparkles": WandSparkles,
};

/** 선언하지 않았거나 모르는 이름의 카드 아이콘이다 */
const DEFAULT_CARD_ICON = Sparkles;

/** 범주마다 칩의 아이콘과 카드 아이콘 상자의 색이다. 색은 에이전트 이름표와 같은 테마 토큰을 쓴다 */
const CATEGORY_LOOK: Record<
  UseCaseCategory,
  { icon: LucideIcon; tone: string }
> = {
  daily: { icon: Sun, tone: "bg-agent-amber-soft text-agent-amber" },
  mail: { icon: Mail, tone: "bg-agent-blue-soft text-agent-blue" },
  writing: { icon: PenLine, tone: "bg-agent-rose-soft text-agent-rose" },
  shopping: {
    icon: ShoppingBag,
    tone: "bg-agent-green-soft text-agent-green",
  },
  travel: { icon: Plane, tone: "bg-agent-teal-soft text-agent-teal" },
  life: { icon: IdCard, tone: "bg-agent-orange-soft text-agent-orange" },
  health: { icon: HeartPulse, tone: "bg-agent-green-soft text-agent-green" },
  money: { icon: Wallet, tone: "bg-agent-violet-soft text-agent-violet" },
  other: { icon: Shapes, tone: "bg-agent-slate-soft text-agent-slate" },
};

/** 칩의 아이콘이다. 「전체」 는 격자다 */
export function CategoryIcon({ filter }: { filter: CategoryFilter }) {
  const Icon =
    filter === ALL_CATEGORIES ? LayoutGrid : CATEGORY_LOOK[filter].icon;
  return <Icon aria-hidden className="size-4 shrink-0" />;
}

/** 카드 왼쪽의 아이콘 상자다. 색은 범주, 그림은 사례가 정한다. `small` 은 연결 화면 예시 줄처럼 한 줄 높이에 넣을 때 쓴다 */
export function CardIcon({
  card,
  small = false,
}: {
  card: UseCaseCard;
  small?: boolean;
}) {
  const name = iconOf(card);
  const Icon = name === null ? DEFAULT_CARD_ICON : CARD_ICONS[name];
  return (
    <span
      data-testid="use-case-icon"
      data-category={categoryOf(card)}
      data-icon={name ?? "default"}
      className={cn(
        "grid shrink-0 place-items-center rounded-md",
        small ? "size-7" : "size-10",
        CATEGORY_LOOK[categoryOf(card)].tone,
      )}
    >
      <Icon aria-hidden className={small ? "size-4" : "size-5"} />
    </span>
  );
}

/** 비서의 제안 카드의 아이콘 상자다. 색과 그림은 제안의 범주가 정한다 */
export function SuggestionIcon({ category }: { category: string }) {
  const look = CATEGORY_LOOK[categoryOfName(category)];
  const Icon = look.icon;
  return (
    <span
      data-testid="use-case-icon"
      data-category={categoryOfName(category)}
      className={cn(
        "grid size-10 shrink-0 place-items-center rounded-md",
        look.tone,
      )}
    >
      <Icon aria-hidden className="size-5" />
    </span>
  );
}

/** 「이어서 하기」 카드의 아이콘 상자다. 하다 만 일은 범주가 없어 한 모양이다 */
export function ResumeIcon() {
  return (
    <span className="grid size-10 shrink-0 place-items-center rounded-md bg-primary-soft text-primary">
      <History aria-hidden className="size-5" />
    </span>
  );
}
