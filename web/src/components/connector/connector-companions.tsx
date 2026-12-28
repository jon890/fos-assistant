import Link from "next/link";
import { COMPACT_BUTTON } from "@/components/connector/compact-button";
import { Button } from "@/components/ui/button";
import type { ConnectorCompanion } from "@/lib/connection";

export function ConnectorCompanions({
  companions,
}: {
  companions: ConnectorCompanion[];
}) {
  const suggested = companions.filter((companion) => !companion.connected);
  if (suggested.length === 0) return null;

  return (
    <section className="space-y-2">
      <h2 className="text-sm font-semibold">함께 연결하면 좋은 플러그인</h2>
      <ul className="divide-y divide-border rounded-md border border-border">
        {suggested.map(({ id, title, reason }) => (
          <li
            key={id}
            className="flex flex-wrap items-center gap-2 p-3 text-sm"
          >
            <div className="min-w-0 flex-1 wrap-anywhere">
              <p className="font-medium">{title}</p>
              <p className="text-muted-foreground">{reason}</p>
            </div>
            <Button asChild variant="outline" className={COMPACT_BUTTON}>
              <Link href={`/connections/${id}`} prefetch={false}>
                연결 화면 열기<span className="sr-only"> ({title})</span>
              </Link>
            </Button>
          </li>
        ))}
      </ul>
    </section>
  );
}
