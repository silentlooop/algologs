import { IconDownload, IconFileTypePdf } from '@tabler/icons-react';
import Button from '../Button';
import Card from '../Card';
import CardHeader from '../CardHeader';
import ComplexityValue from '../ComplexityValue';
import { exportJson, exportPdf } from '../../lib/exportReport';

export const REPORT_ROWS = [
  ['Time · best', 'best'],
  ['Time · average', 'average'],
  ['Time · worst', 'worst'],
  ['Space', 'space'],
];

export default function ReportTable({ analysis }) {
  const llm = analysis.llmAvailable;
  return (
    <Card className="animate-fade-in">
      <CardHeader
        title="Complexity report"
        subtitle="Measured values are the primary answer; AI values are for comparison."
        actions={
          <>
            <Button variant="secondary" size="sm" onClick={() => exportJson(analysis)}>
              <IconDownload size={14} stroke={1.8} /> JSON
            </Button>
            <Button size="sm" onClick={() => exportPdf(analysis)}>
              <IconFileTypePdf size={14} stroke={1.8} /> PDF
            </Button>
          </>
        }
      />
      <div className="overflow-x-auto rounded-md border border-cream-border">
        <table className="w-full border-collapse text-left text-sm tracking-tight">
          <thead>
            <tr className="bg-cream/70">
              {['Metric', 'Measured', 'Expected', 'Optimized'].map((h) => (
                <th key={h} className="px-4 py-3 text-[0.75rem] font-medium uppercase tracking-tight text-ink-muted first:pl-5">
                  {h}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {REPORT_ROWS.map(([label, key]) => (
              <tr key={key} className="border-t border-cream-border">
                <td className="py-3 pl-5 pr-4 text-ink-secondary">{label}</td>
                <td className="px-4 py-3">
                  <ComplexityValue value={analysis.measured?.[key]} size="sm" />
                </td>
                <td className="px-4 py-3">
                  <ComplexityValue value={llm ? analysis.expected?.[key] : null} size="sm" tone="muted" />
                </td>
                <td className="px-4 py-3">
                  <ComplexityValue value={llm ? analysis.optimized?.[key] : null} size="sm" tone="olive" />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </Card>
  );
}
