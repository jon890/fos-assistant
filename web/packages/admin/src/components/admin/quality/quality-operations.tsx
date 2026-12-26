import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import { QualityBrowserGuide } from "../quality-browser-guide.tsx";
import { QualityTaskOutcomes } from "../quality-task-outcomes.tsx";
import { QualityToolDenials } from "../quality-tool-denials.tsx";

/** 품질의 「운영 지표」 탭이다. 평가가 아니라 실제 사용에서 나온 값 셋을 보인다. */
export function QualityOperations() {
  return (
    <PageFrame
      title="운영 지표"
      description="평가가 아니라 실제로 맡긴 일에서 센 값이에요."
    >
      <div className="space-y-6">
        <QualityTaskOutcomes />
        <QualityBrowserGuide />
        <QualityToolDenials />
      </div>
    </PageFrame>
  );
}
