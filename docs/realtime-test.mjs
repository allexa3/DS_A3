// End-to-end check of the real-time features through the reverse proxy (needs Node 22+, no dependencies).
//   ADMIN_PASSWORD=... DATA_MQ_PASSWORD=... node docs/realtime-test.mjs [http://localhost]
// 1. admin + client log in, both open a WebSocket (first frame = AUTH)
// 2. client writes "hello"      -> the rule based bot answers the client, the admin sees the client's message (with user id)
// 3. admin replies to the client -> the client receives it
// 4. a device with a tiny maximum is created and a reading is sent through the Data Collection Broker
//    -> load balancer -> monitoring replica -> overconsumption alert pushed to the client AND the administrator
const BASE = process.argv[2] || 'http://localhost';
const WS = BASE.replace(/^http/, 'ws') + '/ws';
const ADMIN = process.env.ADMIN_USERNAME || 'admin';
const ADMIN_PASS = process.env.ADMIN_PASSWORD;
const MQ_USER = process.env.DATA_MQ_USER || 'simulator';
const MQ_PASS = process.env.DATA_MQ_PASSWORD;
const MQ_PORT = process.env.DATA_MQ_MANAGEMENT_PORT || '15673';
if (!ADMIN_PASS) { console.error('set ADMIN_PASSWORD'); process.exit(2); }

const json = { 'Content-Type': 'application/json' };
let failures = 0;
const check = (ok, what) => { console.log(`${ok ? 'PASS' : 'FAIL'}  ${what}`); if (!ok) failures++; };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function api(path, { method = 'GET', body, token } = {}) {
  const res = await fetch(BASE + path, { method, headers: { ...json, ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: body && JSON.stringify(body) });
  const text = await res.text();
  return { status: res.status, body: text ? JSON.parse(text) : null };
}

function connect(token, label) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(WS);
    const frames = [];
    ws.onopen = () => ws.send(JSON.stringify({ type: 'AUTH', token }));
    ws.onmessage = (e) => {
      const f = JSON.parse(e.data);
      frames.push(f);
      if (f.type === 'AUTH_OK') resolve({ ws, frames, label });
    };
    ws.onerror = () => reject(new Error(`${label}: WebSocket error`));
    setTimeout(() => reject(new Error(`${label}: no AUTH_OK within 10 s`)), 10000);
  });
}
async function waitFor(conn, predicate, ms = 15000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const hit = conn.frames.find(predicate);
    if (hit) return hit;
    await sleep(200);
  }
  return null;
}

// ---- security: a connection that does not authenticate is refused
const bad = await new Promise((resolve) => {
  const ws = new WebSocket(WS);
  ws.onopen = () => ws.send(JSON.stringify({ type: 'AUTH', token: 'not-a-token' }));
  ws.onclose = (e) => resolve(e.code);
  setTimeout(() => resolve(null), 8000);
});
check(bad === 1008, `invalid token is rejected and the socket closed (close code ${bad})`);

const adminLogin = await api('/api/auth/login', { method: 'POST', body: { username: ADMIN, password: ADMIN_PASS } });
check(adminLogin.status === 200, 'admin login');
const adminToken = adminLogin.body.token;

const stamp = Date.now().toString(36);
const created = await api('/api/users', { method: 'POST', token: adminToken,
  body: { username: `chat_${stamp}`, password: 'secret123', name: 'Chat Demo', email: `chat_${stamp}@example.com`, role: 'CLIENT' } });
check(created.status === 201 || created.status === 200, `client created (${created.status})`);
const clientId = created.body.id;
const clientLogin = await api('/api/auth/login', { method: 'POST', body: { username: `chat_${stamp}`, password: 'secret123' } });

const admin = await connect(adminToken, 'admin');
const client = await connect(clientLogin.body.token, 'client');
check(true, 'admin and client WebSockets authenticated');

// ---- chat: rule based answer
client.ws.send(JSON.stringify({ type: 'CHAT', text: 'Hello!' }));
const botReply = await waitFor(client, (f) => f.type === 'CHAT' && f.message.senderRole === 'BOT');
check(!!botReply, `rule-based bot answered the client: "${botReply?.message.text.slice(0, 60)}..."`);
const forwarded = await waitFor(admin, (f) => f.type === 'CHAT' && f.message.senderRole === 'CLIENT' && f.message.conversationId === clientId);
check(!!forwarded, 'administrator received the client message together with the user id');

// ---- chat: administrator reply
admin.ws.send(JSON.stringify({ type: 'CHAT', text: 'Hi, this is the administrator.', to: clientId }));
const adminReply = await waitFor(client, (f) => f.type === 'CHAT' && f.message.senderRole === 'ADMIN');
check(!!adminReply, 'client received the administrator reply');

// ---- a client cannot write into somebody else's conversation (the "to" field is ignored for clients)
client.ws.send(JSON.stringify({ type: 'CHAT', text: 'spoof', to: '00000000-0000-0000-0000-000000000000' }));
const spoof = await waitFor(admin, (f) => f.type === 'CHAT' && f.message.text === 'spoof');
check(spoof && spoof.message.conversationId === clientId, 'a client message always stays in the client\'s own conversation');

// ---- history over REST
const history = await api('/api/support/messages', { token: clientLogin.body.token });
check(history.status === 200 && history.body.length >= 3, `chat history via REST (${history.body?.length} messages)`);
const forbidden = await api('/api/support/conversations', { token: clientLogin.body.token });
check(forbidden.status === 403, 'a client cannot list all conversations (403)');

// ---- overconsumption notification
if (MQ_PASS) {
  const device = await api('/api/devices', { method: 'POST', token: adminToken, body: { name: `Alert demo ${stamp}`, description: 'test', maxConsumption: 0.1 } });
  await api(`/api/devices/${device.body.id}/user`, { method: 'PUT', token: adminToken, body: { userId: clientId } });
  await sleep(3000); // device event -> monitoring replicas
  const reading = { timestamp: new Date().toISOString().slice(0, 13) + ':00:00Z', device_id: device.body.id, measurement_value: 0.9 };
  const pub = await fetch(`http://localhost:${MQ_PORT}/api/exchanges/%2F/amq.default/publish`, {
    method: 'POST', headers: { ...json, Authorization: 'Basic ' + Buffer.from(`${MQ_USER}:${MQ_PASS}`).toString('base64') },
    body: JSON.stringify({ properties: { content_type: 'application/json' }, routing_key: 'device-measurements', payload: JSON.stringify(reading), payload_encoding: 'string' }) });
  check(pub.ok, 'reading published to device-measurements (consumed by the load balancer)');
  const alertForClient = await waitFor(client, (f) => f.type === 'NOTIFICATION');
  const alertForAdmin = await waitFor(admin, (f) => f.type === 'NOTIFICATION' && f.data.deviceId === device.body.id);
  check(!!alertForClient, `client received: ${alertForClient?.message}`);
  check(!!alertForAdmin, 'administrator received the overconsumption alert too');
  await api(`/api/devices/${device.body.id}`, { method: 'DELETE', token: adminToken });
} else {
  console.log('SKIP  overconsumption test (set DATA_MQ_PASSWORD)');
}

await api(`/api/users/${clientId}`, { method: 'DELETE', token: adminToken });
admin.ws.close(); client.ws.close();
console.log(failures ? `\n${failures} check(s) FAILED` : '\nAll checks passed');
process.exit(failures ? 1 : 0);
