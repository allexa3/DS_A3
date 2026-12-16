import { useRealtime } from '../realtime.jsx';

/** Overconsumption alerts pushed by the server. They stay until dismissed. */
export default function AlertToasts() {
  const { alerts, dismissAlert, clearAlerts } = useRealtime();
  if (alerts.length === 0) return null;
  return (
    <div className="toasts" aria-live="assertive">
      {alerts.length > 1 && (
        <button className="link small toasts-clear" onClick={clearAlerts}>Dismiss all ({alerts.length})</button>
      )}
      {alerts.slice(0, 4).map((a) => (
        <div key={a.id} className="toast" role="alert">
          <div>
            <strong>Overconsumption alert</strong>
            <p>{a.message}</p>
            <span className="muted small">{a.receivedAt.toLocaleTimeString()}</span>
          </div>
          <button className="link" onClick={() => dismissAlert(a.id)} aria-label="Dismiss alert">Dismiss</button>
        </div>
      ))}
    </div>
  );
}
