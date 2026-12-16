import { useEffect, useRef, useState } from 'react';
import { api } from '../api.js';
import { useAuth } from '../auth.jsx';
import { mergeMessages, ROLE_LABEL, useRealtime } from '../realtime.jsx';

/** Floating customer-support chat of a client: rules, AI assistant and administrators answer in the same thread. */
export default function ChatWidget() {
  const { session } = useAuth();
  const { status, sendChat, subscribe } = useRealtime();
  const [open, setOpen] = useState(false);
  const [messages, setMessages] = useState([]);
  const [text, setText] = useState('');
  const [unread, setUnread] = useState(0);
  const [notice, setNotice] = useState('');
  const openRef = useRef(open);
  const bottom = useRef(null);
  openRef.current = open;

  // history written before this page was opened; reloaded after a reconnect to fill the gap
  useEffect(() => {
    if (status !== 'online') return;
    api.support.myMessages().then((history) => setMessages((m) => mergeMessages(m, history))).catch(() => {});
  }, [status]);

  useEffect(() => subscribe((frame) => {
    if (frame.type === 'ERROR') {
      setNotice(frame.message);
      return;
    }
    const m = frame.message;
    if (!m || m.conversationId !== session.userId) return;
    setMessages((current) => mergeMessages(current, [m]));
    if (!openRef.current && m.senderRole !== 'CLIENT') setUnread((n) => n + 1);
  }), [subscribe, session.userId]);

  useEffect(() => {
    if (open) {
      setUnread(0);
      bottom.current?.scrollIntoView({ block: 'end' });
    }
  }, [open, messages]);

  const submit = (e) => {
    e.preventDefault();
    const value = text.trim();
    if (!value) return;
    if (sendChat(value)) {
      setText('');
      setNotice('');
    } else {
      setNotice('Not connected. Your message was not sent, try again in a moment.');
    }
  };

  if (!open) {
    return (
      <button className="chat-fab" onClick={() => setOpen(true)} aria-label="Open support chat">
        Support chat{unread > 0 && <span className="badge">{unread}</span>}
      </button>
    );
  }
  return (
    <section className="chat" aria-label="Support chat">
      <header>
        <strong>Support chat</strong>
        <span className={`live ${status}`}>{status === 'online' ? 'Live' : 'Offline'}</span>
        <button className="link" onClick={() => setOpen(false)} aria-label="Close chat">Close</button>
      </header>
      <div className="chat-log">
        {messages.length === 0 && <p className="muted small">Ask a question about your devices, charts or alerts. An assistant answers right away and administrators can join the conversation.</p>}
        {messages.map((m) => (
          <div key={m.id} className={`bubble ${m.senderRole === 'CLIENT' ? 'mine' : 'theirs'}`}>
            <span className="who-label">{m.senderRole === 'CLIENT' ? 'You' : ROLE_LABEL[m.senderRole] || m.senderName}</span>
            <p>{m.text}</p>
            <span className="muted small">{new Date(m.timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</span>
          </div>
        ))}
        <div ref={bottom} />
      </div>
      {notice && <p className="chat-notice" role="alert">{notice}</p>}
      <form onSubmit={submit} className="chat-form">
        <input value={text} onChange={(e) => setText(e.target.value)} maxLength={1000} placeholder="Type your message…" aria-label="Message" />
        <button className="btn primary" disabled={!text.trim()}>Send</button>
      </form>
    </section>
  );
}
