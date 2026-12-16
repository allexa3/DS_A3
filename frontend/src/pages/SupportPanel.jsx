import { useCallback, useEffect, useRef, useState } from 'react';
import { api, describeError } from '../api.js';
import { Alert } from '../components/ui.jsx';
import { mergeMessages, ROLE_LABEL, useRealtime } from '../realtime.jsx';

/** Administrator console: every client conversation, live. Messages carry the user identifier (conversationId). */
export default function SupportPanel({ onUnread }) {
  const { status, sendChat, subscribe } = useRealtime();
  const [conversations, setConversations] = useState({});   // userId -> { userId, username, lastMessage, lastSenderRole, lastAt }
  const [threads, setThreads] = useState({});               // userId -> messages
  const [unread, setUnread] = useState({});                 // userId -> count
  const [selected, setSelected] = useState(null);
  const [text, setText] = useState('');
  const [error, setError] = useState('');
  const selectedRef = useRef(null);
  const bottom = useRef(null);
  selectedRef.current = selected;

  const loadConversations = useCallback(() => {
    api.support.conversations()
      .then((list) => setConversations((current) => {
        const next = { ...current };
        list.forEach((c) => { if (!next[c.userId] || next[c.userId].lastAt < c.lastAt) next[c.userId] = c; });
        return next;
      }))
      .catch((e) => setError(describeError(e)));
  }, []);

  useEffect(() => { if (status === 'online') loadConversations(); }, [status, loadConversations]);

  useEffect(() => subscribe((frame) => {
    if (frame.type === 'ERROR') {
      setError(frame.message);
      return;
    }
    const m = frame.message;
    if (!m) return;
    const id = m.conversationId;
    setConversations((current) => ({
      ...current,
      [id]: {
        userId: id,
        username: m.senderRole === 'CLIENT' ? m.senderName : current[id]?.username || `user ${id.slice(0, 8)}`,
        lastMessage: m.text,
        lastSenderRole: m.senderRole,
        lastAt: m.timestamp,
      },
    }));
    setThreads((current) => ({ ...current, [id]: mergeMessages(current[id] || [], [m]) }));
    if (m.senderRole === 'CLIENT' && selectedRef.current !== id) {
      setUnread((u) => ({ ...u, [id]: (u[id] || 0) + 1 }));
    }
  }), [subscribe]);

  const select = (id) => {
    setSelected(id);
    setUnread((u) => ({ ...u, [id]: 0 }));
    setError('');
    api.support.conversation(id)
      .then((history) => setThreads((t) => ({ ...t, [id]: mergeMessages(t[id] || [], history) })))
      .catch((e) => setError(describeError(e)));
  };

  useEffect(() => {
    onUnread(Object.values(unread).reduce((a, b) => a + b, 0));
  }, [unread, onUnread]);

  const thread = selected ? threads[selected] || [] : [];
  useEffect(() => { bottom.current?.scrollIntoView({ block: 'end' }); }, [thread.length, selected]);

  const send = (e) => {
    e.preventDefault();
    const value = text.trim();
    if (!value || !selected) return;
    if (sendChat(value, selected)) {
      setText('');
      setError('');
    } else {
      setError('Not connected. The message was not sent.');
    }
  };

  const list = Object.values(conversations).sort((a, b) => b.lastAt.localeCompare(a.lastAt));

  return (
    <section className="support">
      <Alert onClose={() => setError('')}>{error}</Alert>
      <div className="support-grid">
        <ul className="conv-list" aria-label="Conversations">
          {list.length === 0 && <li className="muted small conv-empty">No conversations yet. Messages written by clients appear here instantly.</li>}
          {list.map((c) => (
            <li key={c.userId}>
              <button className={selected === c.userId ? 'on' : ''} onClick={() => select(c.userId)}>
                <span className="conv-top">
                  <strong>{c.username}</strong>
                  {unread[c.userId] > 0 && <span className="badge">{unread[c.userId]}</span>}
                </span>
                <span className="muted small conv-last">{ROLE_LABEL[c.lastSenderRole] || c.lastSenderRole}: {c.lastMessage}</span>
              </button>
            </li>
          ))}
        </ul>
        <div className="thread">
          {!selected && <p className="muted">Select a conversation to read it and reply.</p>}
          {selected && (
            <>
              <h2>{conversations[selected]?.username} <span className="muted small">user id {selected}</span></h2>
              <div className="chat-log">
                {thread.map((m) => (
                  <div key={m.id} className={`bubble ${m.senderRole === 'ADMIN' ? 'mine' : 'theirs'}`}>
                    <span className="who-label">{ROLE_LABEL[m.senderRole] || m.senderRole}{m.senderRole === 'ADMIN' || m.senderRole === 'CLIENT' ? ` · ${m.senderName}` : ''}</span>
                    <p>{m.text}</p>
                    <span className="muted small">{new Date(m.timestamp).toLocaleString()}</span>
                  </div>
                ))}
                <div ref={bottom} />
              </div>
              <form onSubmit={send} className="chat-form">
                <input value={text} onChange={(e) => setText(e.target.value)} maxLength={1000} placeholder="Reply to this client…" aria-label="Reply" />
                <button className="btn primary" disabled={!text.trim() || status !== 'online'}>Send</button>
              </form>
            </>
          )}
        </div>
      </div>
    </section>
  );
}
