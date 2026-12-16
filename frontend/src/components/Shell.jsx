import { useAuth } from '../auth.jsx';
import { useRealtime } from '../realtime.jsx';
import AlertToasts from './AlertToasts.jsx';

export default function Shell({ title, children }) {
  const { session, logout } = useAuth();
  const { status } = useRealtime();
  return (
    <div className="shell">
      <header className="topbar">
        <div className="brand">Energy Management</div>
        <div className="who">
          <span className={`live ${status}`} title="Real-time connection (notifications and chat)">
            {status === 'online' ? 'Live' : status === 'connecting' ? 'Connecting…' : 'Offline'}
          </span>
          <span>
            {session.username} <span className="role">{session.role === 'ADMIN' ? 'Administrator' : 'Client'}</span>
          </span>
          <button className="btn ghost" onClick={logout}>Sign out</button>
        </div>
      </header>
      <AlertToasts />
      <main className="content">
        <h1>{title}</h1>
        {children}
      </main>
    </div>
  );
}
