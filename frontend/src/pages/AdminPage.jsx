import { useState } from 'react';
import Shell from '../components/Shell.jsx';
import UsersPanel from './UsersPanel.jsx';
import DevicesPanel from './DevicesPanel.jsx';
import SupportPanel from './SupportPanel.jsx';

export default function AdminPage() {
  const [tab, setTab] = useState('users');
  const [unread, setUnread] = useState(0);
  return (
    <Shell title="Administration">
      <div className="tabs" role="tablist">
        <button role="tab" aria-selected={tab === 'users'} className={tab === 'users' ? 'on' : ''} onClick={() => setTab('users')}>Users</button>
        <button role="tab" aria-selected={tab === 'devices'} className={tab === 'devices' ? 'on' : ''} onClick={() => setTab('devices')}>Devices</button>
        <button role="tab" aria-selected={tab === 'support'} className={tab === 'support' ? 'on' : ''} onClick={() => setTab('support')}>
          Support chat{unread > 0 && <span className="badge">{unread}</span>}
        </button>
      </div>
      {tab === 'users' && <UsersPanel />}
      {tab === 'devices' && <DevicesPanel />}
      {/* always mounted: keeps receiving messages (and counting unread ones) while another tab is open */}
      <div hidden={tab !== 'support'}><SupportPanel onUnread={setUnread} /></div>
    </Shell>
  );
}
