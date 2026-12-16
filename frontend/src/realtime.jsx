import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { useAuth } from './auth.jsx';

/**
 * One WebSocket per signed-in browser tab, shared by the whole application.
 *  - the token is NOT put in the URL: it is sent as the first frame ({type:'AUTH'}) and validated by the server
 *  - NOTIFICATION frames (overconsumption alerts) are kept in `alerts`
 *  - CHAT / ERROR frames are handed to the components that subscribed with `subscribe(fn)`
 *  - the connection is re-opened with exponential back-off; a 25 s PING keeps it alive through proxies
 */
const RealtimeContext = createContext(null);
const MAX_ALERTS = 20;

export function RealtimeProvider({ children }) {
  const { session } = useAuth();
  const token = session?.token;
  const [status, setStatus] = useState('offline');     // offline | connecting | online
  const [alerts, setAlerts] = useState([]);
  const listeners = useRef(new Set());
  const socket = useRef(null);

  useEffect(() => {
    if (!token) {
      setAlerts([]);
      setStatus('offline');
      return undefined;
    }
    let stopped = false;
    let retry = 0;
    let retryTimer;
    let pingTimer;

    const connect = () => {
      setStatus('connecting');
      const scheme = window.location.protocol === 'https:' ? 'wss' : 'ws';
      const ws = new WebSocket(`${scheme}://${window.location.host}/ws`);
      socket.current = ws;

      ws.onopen = () => ws.send(JSON.stringify({ type: 'AUTH', token }));

      ws.onmessage = (event) => {
        let frame;
        try {
          frame = JSON.parse(event.data);
        } catch {
          return;
        }
        if (frame.type === 'AUTH_OK') {
          retry = 0;
          setStatus('online');
          pingTimer = setInterval(() => {
            if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify({ type: 'PING' }));
          }, 25000);
        } else if (frame.type === 'NOTIFICATION') {
          const alert = { id: `${Date.now()}-${Math.random().toString(36).slice(2)}`, receivedAt: new Date(), ...frame };
          setAlerts((current) => [alert, ...current].slice(0, MAX_ALERTS));
        } else if (frame.type === 'CHAT' || frame.type === 'ERROR') {
          listeners.current.forEach((fn) => fn(frame));
        }
      };

      ws.onclose = (event) => {
        clearInterval(pingTimer);
        if (socket.current === ws) socket.current = null;
        setStatus('offline');
        // 1008 = policy violation (token rejected): reconnecting with the same token cannot succeed
        if (stopped || event.code === 1008) return;
        retryTimer = setTimeout(connect, Math.min(1000 * 2 ** retry, 15000));
        retry += 1;
      };
    };

    connect();
    return () => {
      stopped = true;
      clearTimeout(retryTimer);
      clearInterval(pingTimer);
      if (socket.current) socket.current.close();
      socket.current = null;
    };
  }, [token]);

  /** Sends a chat message; `to` (the client's user id) is only used by administrators. Returns false if offline. */
  const sendChat = useCallback((text, to) => {
    const ws = socket.current;
    if (!ws || ws.readyState !== WebSocket.OPEN) return false;
    ws.send(JSON.stringify({ type: 'CHAT', text, to }));
    return true;
  }, []);

  const subscribe = useCallback((fn) => {
    listeners.current.add(fn);
    return () => listeners.current.delete(fn);
  }, []);

  const dismissAlert = useCallback((id) => setAlerts((current) => current.filter((a) => a.id !== id)), []);
  const clearAlerts = useCallback(() => setAlerts([]), []);

  const value = useMemo(
    () => ({ status, alerts, dismissAlert, clearAlerts, sendChat, subscribe }),
    [status, alerts, dismissAlert, clearAlerts, sendChat, subscribe],
  );
  return <RealtimeContext.Provider value={value}>{children}</RealtimeContext.Provider>;
}

export const useRealtime = () => useContext(RealtimeContext);

/** Adds new messages to a list, ignoring ones already present (history and live frames overlap), oldest first. */
export function mergeMessages(current, incoming) {
  const byId = new Map(current.map((m) => [m.id, m]));
  incoming.forEach((m) => byId.set(m.id, m));
  return [...byId.values()].sort((a, b) => a.timestamp.localeCompare(b.timestamp));
}

export const ROLE_LABEL = { CLIENT: 'Client', ADMIN: 'Administrator', BOT: 'Support Bot', AI: 'AI Assistant' };
