import { Notice } from "@/components/ui/notice";
import type { PreparedDisplay } from "@/lib/prepared-display";

export function PreparedDisplayView({ display }: { display: PreparedDisplay }) {
  return (
    <section data-testid="approval-prepared-display" className="space-y-2">
      <h4 className="font-medium">{display.title}</h4>
      <dl className="grid grid-cols-2 gap-2">
        {[...display.scope, ...display.rows].map(({ label, value }, index) => (
          <div key={index} className="min-w-0">
            <dt className="text-xs text-muted-foreground">{label}</dt>
            <dd className="whitespace-pre-wrap break-all">{value}</dd>
          </div>
        ))}
      </dl>
      {display.notices.map(({ tone, text }, index) => (
        <Notice key={index} variant={tone}>
          {text}
        </Notice>
      ))}
    </section>
  );
}
