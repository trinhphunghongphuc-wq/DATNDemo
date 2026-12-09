import { useEffect, useState } from "react";
import axiosClient from "../../api/axiosClient";

export default function FirestoreTelemetryPanel({ batchId }) {
  const [vehicles, setVehicles] = useState(null);
  const [unavailable, setUnavailable] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    let poll;

    async function refresh() {
      let enabled = true;
      try {
        const { data } = await axiosClient.get(
          `/distributor/batches/${batchId}/firestore-telemetry`,
          { signal: controller.signal, timeout: 8000 }
        );
        if (controller.signal.aborted) return;
        enabled = data.enabled;
        setVehicles(enabled ? data.vehicles : null);
        setUnavailable(false);
      } catch {
        if (!controller.signal.aborted) setUnavailable(true);
      }
      if (enabled && !controller.signal.aborted) {
        poll = window.setTimeout(refresh, 10000);
      }
    }

    refresh();
    return () => {
      controller.abort();
      window.clearTimeout(poll);
    };
  }, [batchId]);

  if (!vehicles && !unavailable) return null;

  return (
    <section className="rounded-xl border border-slate-800 bg-[#111827] p-4">
      <h2 className="font-semibold">Giám sát vận chuyển qua Cloud Firestore</h2>
      {unavailable ? (
        <p className="mt-2 text-sm text-amber-300" role="status">
          Tạm thời không đọc được Firestore. Hệ thống sẽ tự thử lại.
        </p>
      ) : vehicles.length === 0 ? (
        <p className="mt-2 text-sm text-slate-400" role="status">
          Chưa có điểm đo được đồng bộ cho lô này.
        </p>
      ) : (
        <ul className="mt-3 space-y-2">
          {vehicles.map((point) => (
            <li key={point.vehicleId} className="rounded-lg border border-slate-700 p-3 text-sm">
              <div className="flex flex-wrap items-center gap-x-4 gap-y-1">
                <span className="font-semibold">Xe #{point.vehicleId}</span>
                <span className="text-emerald-300">Sequence {point.sequence}</span>
                <span className="text-slate-300">{point.recordKey}</span>
              </div>
              <p className="mt-1 text-xs text-slate-400">
                Nhận lúc {new Date(point.receivedAt).toLocaleString("vi-VN")}
              </p>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
