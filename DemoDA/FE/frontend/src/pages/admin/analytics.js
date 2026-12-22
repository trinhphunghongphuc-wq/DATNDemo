export const models = ["FULL_ON_CHAIN", "HASH_PER_RECORD", "MERKLE_BATCHING"];

// GET /admin/evaluations trả các dòng tổng hợp, mới nhất trước.
// Chỉ chọn một run hoàn chỉnh cho mỗi cặp (số lần lặp, số bản ghi).
export function groupRuns(history) {
  const runs = new Map();
  for (const row of history) {
    const { runId, recordCount: n, repetitions: reps, evaluationModel } = row;
    if (!runId || !models.includes(evaluationModel)) continue;
    if (!runs.has(runId)) runs.set(runId, { runId, n, reps, values: [] });
    const run = runs.get(runId);
    const index = models.indexOf(evaluationModel);
    if (run.n !== n || run.reps !== reps || index in run.values) run.invalid = true;
    run.values[index] = Number(row.totalGasUsed);
  }
  const groups = new Map();
  for (const run of runs.values()) {
    const { n, reps, values } = run;
    if (run.invalid || ![n, reps].every(x => Number.isInteger(x) && x > 0) ||
        !models.every((_, i) => Number.isFinite(values[i]) && values[i] > 0)) continue;
    const key = reps + ":" + n;
    if (!groups.has(key)) groups.set(key, run);
  }
  return [...groups.values()].sort((a, b) => a.n - b.n);
}

// Đọc đúng định dạng CSV tổng hợp do proofCsv xuất, không gửi file lên máy chủ.
export function readProof(csv) {
  const [header, ...lines] = csv.trim().split(/\r?\n/);
  const fields = header.split(",");
  if (!lines.length || lines.length > 10) throw new Error("groups");
  const seen = new Set();
  let first;
  const rows = lines.map(line => {
    const cells = line.split(",");
    const get = key => cells[fields.indexOf(key)]?.trim();
    const n = Number(get("n"));
    const reps = Number(get("reps"));
    const runId = get("run_id");
    const values = ["generate_median_ms", "verify_median_ms"].map(k => Number(get(k) || NaN));
    if (!first) first = { runId, reps };
    if (!runId || first.runId !== runId || first.reps !== reps ||
        !Number.isInteger(n) || n < 1 || n > 1000 || seen.has(n) ||
        !Number.isInteger(reps) || reps < 1 || !values.every(x => Number.isFinite(x) && x >= 0))
      throw new Error("format");
    seen.add(n);
    return { n, reps, runId, values };
  });
  return rows.sort((a, b) => a.n - b.n);
}
