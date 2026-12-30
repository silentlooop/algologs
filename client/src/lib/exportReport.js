// Client-side report export: JSON download and a printable report (browser "Save as PDF").
import { formatBytes, formatCategory, formatComplexity, formatMismatch, formatMs, formatN, formatSpeedup } from './complexity';

function download(filename, content, type) {
  const url = URL.createObjectURL(new Blob([content], { type }));
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function exportJson(analysis) {
  download(`algologs-analysis-${analysis.publicId}.json`, JSON.stringify(analysis, null, 2), 'application/json');
}

const escapeHtml = (value) =>
  String(value ?? '—').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

const cx = (value) => escapeHtml(formatComplexity(value) ?? '—');

function measurementRows(analysis) {
  const rows = new Map();
  for (const { shape, n, value } of analysis.timeCurve ?? []) {
    rows.set(n, { ...rows.get(n), n, [shape]: value });
  }
  for (const { shape, n, value } of analysis.memoryCurve ?? []) {
    if (shape === 'RANDOM') rows.set(n, { ...rows.get(n), n, memory: value });
  }
  return [...rows.values()].sort((a, b) => a.n - b.n);
}

function reportHtml(analysis) {
  const llm = analysis.llmAvailable;
  const origin = window.location.origin;
  const title = llm && analysis.algorithmName ? analysis.algorithmName : 'Measured result';
  const speedup = formatSpeedup(analysis.speedup?.factor);
  const verification = !llm
    ? 'AI insights unavailable'
    : analysis.verified
      ? '✓ Measurement matches expected'
      : analysis.verified === false
        ? '⚠ Measurement differs from expected'
        : '';
  const rows = [
    ['Time · best', 'best'],
    ['Time · average', 'average'],
    ['Time · worst', 'worst'],
    ['Space', 'space'],
  ];

  return `<!doctype html><html><head><meta charset="utf-8"><title>algologs report #${escapeHtml(analysis.publicId)}</title>
<style>
@font-face{font-family:'Geist Sans';src:url('${origin}/fonts/geist-sans/Geist-Variable.woff2') format('woff2');font-weight:100 900}
@font-face{font-family:'Geist Pixel Square';src:url('${origin}/fonts/geist-pixel/GeistPixel-Square.woff2') format('woff2')}
@page{margin:18mm}
body{font-family:'Geist Sans',sans-serif;letter-spacing:-0.03em;color:#26211D;margin:0}
.px{font-family:'Geist Pixel Square',monospace}
.eyebrow{font-size:10px;text-transform:uppercase;color:#9A9187;margin:0}
h1{font-weight:500;font-size:30px;letter-spacing:-0.05em;margin:6px 0 4px}
h2{font-size:13px;font-weight:600;margin:24px 0 8px;padding-bottom:6px;border-bottom:1px solid #D8CFBF}
.muted{color:#675E57;font-size:12px}
.chip{display:inline-block;border:1px solid #D8CFBF;border-radius:2px;padding:2px 8px;font-size:11px;margin-right:6px}
table{width:100%;border-collapse:collapse;font-size:12px}
th{text-align:left;font-weight:500;font-size:10px;text-transform:uppercase;color:#9A9187;background:#F7F4EC;padding:6px 8px}
td{padding:6px 8px;border-top:1px solid #D8CFBF}
.danger{color:#B96A52}.olive{color:#7E8F6A}
.logo{font-family:'Geist Pixel Square',monospace;font-size:14px;float:right}
</style></head><body>
<span class="logo">algologs</span>
<p class="eyebrow">Analysis #${escapeHtml(analysis.publicId)}${analysis.finishedAt ? ` · ${escapeHtml(new Date(analysis.finishedAt).toLocaleString())}` : ''}</p>
<h1>${escapeHtml(title)}</h1>
<div>${llm && analysis.category ? `<span class="chip">${escapeHtml(formatCategory(analysis.category))}</span>` : ''}${verification ? `<span class="chip">${escapeHtml(verification)}</span>` : ''}${
    analysis.confidence !== null && analysis.confidence !== undefined
      ? `<span class="chip">Confidence <span class="px">${Math.round(analysis.confidence * 100)}%</span></span>`
      : ''
  }${analysis.uncertain ? '<span class="chip">Uncertain</span>' : ''}</div>
${(llm ? analysis.mismatches ?? [] : []).map((m) => `<p class="danger muted">${escapeHtml(formatMismatch(m))}</p>`).join('')}

<h2>Complexity</h2>
<table><thead><tr><th>Metric</th><th>Measured</th><th>Expected</th><th>Optimized</th></tr></thead><tbody>
${rows
  .map(
    ([label, key]) =>
      `<tr><td>${label}</td><td class="px">${cx(analysis.measured?.[key])}</td><td class="px">${llm ? cx(analysis.expected?.[key]) : '—'}</td><td class="px olive">${llm ? cx(analysis.optimized?.[key]) : '—'}</td></tr>`,
  )
  .join('')}
</tbody></table>

${
  llm && (speedup || analysis.hint)
    ? `<h2>Optimization</h2>${speedup ? `<p><span class="px olive" style="font-size:20px">${escapeHtml(speedup)}</span> faster at n = <span class="px">${formatN(analysis.speedup.atN ?? 1000)}</span></p>` : ''}${analysis.hint ? `<p class="muted">${escapeHtml(analysis.hint)}</p>` : ''}`
    : ''
}

<h2>Measurements</h2>
<table><thead><tr><th>n</th><th>Sorted</th><th>Random</th><th>Reversed</th><th>Memory (random)</th></tr></thead><tbody>
${measurementRows(analysis)
  .map(
    (r) =>
      `<tr><td class="px">${formatN(r.n)}</td><td class="px">${r.SORTED !== undefined ? formatMs(r.SORTED) : '—'}</td><td class="px">${r.RANDOM !== undefined ? formatMs(r.RANDOM) : '—'}</td><td class="px">${r.REVERSED !== undefined ? formatMs(r.REVERSED) : '—'}</td><td class="px">${r.memory !== undefined ? formatBytes(r.memory) : '—'}</td></tr>`,
  )
  .join('')}
</tbody></table>
</body></html>`;
}

/** Opens the browser's print dialog for a formatted report; users pick "Save as PDF". */
export function exportPdf(analysis) {
  const iframe = document.createElement('iframe');
  iframe.setAttribute('aria-hidden', 'true');
  iframe.style.cssText = 'position:fixed;right:0;bottom:0;width:0;height:0;border:0;visibility:hidden';
  document.body.appendChild(iframe);
  const doc = iframe.contentDocument;
  doc.open();
  doc.write(reportHtml(analysis));
  doc.close();

  const cleanup = () => iframe.remove();
  const print = () => {
    iframe.contentWindow.addEventListener('afterprint', cleanup, { once: true });
    setTimeout(cleanup, 60000);
    iframe.contentWindow.focus();
    iframe.contentWindow.print();
  };
  // Wait for the fonts so the PDF uses Geist, but never block printing on them.
  Promise.race([doc.fonts?.ready ?? Promise.resolve(), new Promise((r) => setTimeout(r, 1500))]).then(print);
}
