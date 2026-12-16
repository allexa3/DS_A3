# Energy Management System

Distributed Systems – Assignment 1 (request-reply communication), Assignment 2 (asynchronous communication), Project P1 (Docker deployment + reverse proxy) and **Assignment 3 (web sockets and load balancing, deployed on Docker Swarm)**.

Authenticated users access, monitor and manage smart energy metering devices. The system is a set of loosely coupled,
containerized microservices behind a reverse proxy / API gateway.

## Architecture

UML deployment diagram: [`docs/deployment-diagram.puml`](docs/deployment-diagram.puml)
(render with PlantUML, e.g. the IntelliJ or VS Code plugin, or <https://www.plantuml.com/plantuml>).

| Component | Technology | Responsibility |
|---|---|---|
| **Reverse proxy / API gateway** | Traefik v3.6 (Swarm provider) + `forwardAuth` middleware | Only published entry point (port 80, HTTP and WebSocket). Routes requests and asks the Authorization Service to validate the token and the permissions of every protected request before forwarding it. |
| **Frontend** | React 18 (Vite) served by nginx | Login / register, role-based pages. Admin: CRUD on users and devices, assign devices to users, **support chat console**. Client: list of own devices, consumption charts, **chat widget**. Everyone: live overconsumption alert toasts. |
| **Authorization Service** (`auth-service`) | Spring Boot, JWT (HS256), PostgreSQL | Login, register, token generation, token + permission validation for the gateway. Credential Database. |
| **User Management** (`user-service`) | Spring Boot, JPA, PostgreSQL | CRUD on users. User Database. Keeps the credentials in sync with the Authorization Service. |
| **Device Management** (`device-service`) | Spring Boot, JPA, PostgreSQL | CRUD on devices, device ↔ user mapping. Device Database. |

| **Monitoring** (`monitoring-service`, **N replicas**) | Spring Boot, JPA, PostgreSQL, Spring AMQP | *Consumer.* Replica *k* reads **its own ingest queue** `ingest.queue.k`, computes the **hourly totals**, stores them in the (shared) Monitoring Database and publishes an **overconsumption notification** when an hourly total exceeds the device maximum. Exposes the hourly consumption of a device for one day. |
| **Load Balancing Service** (`load-balancer-service`) | Spring Boot, Spring AMQP | *Single consumer* of the queue `device-measurements`. Selects the monitoring replica with a **consistent hash of `device_id`** and forwards the message to that replica's ingest queue. |
| **WebSocket Microservice** (`websocket-service`, **N replicas**) | Spring Boot, Spring WebSocket, Spring AMQP | Transport layer: persistent connections to the browsers (`/ws`), pushes overconsumption alerts and chat messages. |
| **Customer Support Microservice** (`customer-support-service`, **N replicas**) | Spring Boot, JPA, PostgreSQL, Spring AMQP, LLM over HTTPS | Application logic of the chat: rule engine (19 rules), AI assistant (Gemini / OpenAI-compatible), client ↔ administrator chat, chat history (Support Database). |
| **Synchronization Broker** (`sync-broker`) | RabbitMQ 3.13 | Topic exchange `sync.events`. User / device events, overconsumption notifications (`notification.*`) and chat events (`chat.inbound`, `chat.outbound`) travel through it; every consuming service owns a queue bound to it. Not reachable from the host except its management UI. |
| **Data Collection Broker** (`data-broker`) | RabbitMQ 3.13 | Durable queue `device-measurements` (written by the simulator, read **only** by the load balancer) and the per-replica queues `ingest.queue.1 … N`. Its AMQP port is published so the desktop simulator can connect. |
| **Device Data Simulator** (`device-simulator/`) | Java 21, Swing, RabbitMQ client | *Producer.* Standalone desktop application (not a container). Sends `{"timestamp","device_id","measurement_value"}` every 10 minutes. |

Each service has its own database on its own Docker network; the databases are not reachable from anywhere else.

### Request flow

1. The browser sends `POST /api/auth/login` (public route) and receives a JWT plus `userId`, `username` and `role`.
2. For every other API call the frontend sends `Authorization: Bearer <token>`.
3. Traefik calls `GET /api/auth/validate` on the Authorization Service (forwardAuth) with the original method and URI
   (`X-Forwarded-Method`, `X-Forwarded-Uri`). The service checks the signature and expiry of the token, that the user
   still exists, and applies the access rules below.
   - `401` – token missing, invalid or expired; `403` – role not allowed. Traefik returns that response to the browser.
   - `200` – Traefik forwards the request and adds `X-User-Id`, `X-User-Name`, `X-User-Role`.
4. `/api/auth/validate` and `/internal/**` have **no** route in Traefik, so they can only be called from inside the
   Docker network.

### Access rules

| Role | Allowed |
|---|---|
| `ADMIN` | everything under `/api/users/**`, `/api/devices/**`, `/api/monitoring/**` and `/api/support/**` |
| `CLIENT` | `GET /api/users/{ownId}`, `GET /api/devices/user/{ownId}` and `GET /api/monitoring/devices/{id}/hourly` (only for a device assigned to them – checked by the Monitoring service), `GET /api/support/messages` |
| none | `POST /api/auth/login`, `POST /api/auth/register`, Swagger UIs (and the `/ws` upgrade, which authenticates itself with the first frame) |

Self-registration always creates a `CLIENT`. The first administrator is created at startup from `ADMIN_USERNAME` /
`ADMIN_PASSWORD` (see below).

### Keeping users and credentials consistent

The User service owns the user data; the Authorization Service owns the credentials (BCrypt hashes). When a user is
created, updated or deleted, the User service calls `PUT/DELETE /internal/credentials/{userId}` on the Authorization
Service. If that call fails, the operation fails with `503` (a user that was just created is rolled back). Because the
gateway also checks that the user still exists in the Credential Database, deleting a user invalidates their token
immediately.

## Asynchronous communication (Assignment 2)

```
 Device Data Simulator --(JSON, AMQP)--> [ Data Collection Broker: queue device-measurements ] --> Monitoring service --> Monitoring DB

 User service   --user.created|updated|deleted-->  [ Synchronization Broker: topic exchange sync.events ]
 Device service --device.created|updated|deleted-->        |  queue sync.device-service.users      (binding user.*)   --> Device service
                                                           |  queue sync.monitoring-service.devices (binding device.*) --> Monitoring service
```

**Measurements.** The simulator sends one reading per device every 10 minutes. `measurement_value` is the energy (kWh)
consumed in that 10-minute interval. The Monitoring service logs every message it extracts from the queue
(`[data-broker] message extracted from queue: ...`), stores the raw reading and adds it to the total of its full hour
(`hourly_consumption`). A reading with the same device and timestamp is ignored, so a redelivered message is never counted
twice. Readings of unknown devices and malformed messages are logged and dropped (no endless redelivery).

**Synchronization.** Every synchronization event is published to the Synchronization Broker, as JSON, with the routing key
`user.*` / `device.*`:

| Event | Published by | Consumed by | Effect |
|---|---|---|---|
| `user.created` / `user.updated` | User service | Device service | user id (+ username, role) is upserted into the local `user_refs` table |
| `user.deleted` | User service | Device service | local copy removed, devices of that user are unassigned (and `device.updated` is published) |
| `device.created` / `device.updated` (also assign / unassign) | Device service | Monitoring service | device id, name, max consumption and owner are upserted into `device_refs` |
| `device.deleted` | Device service | Monitoring service | device and its measurements are removed |

The password never leaves the User service. At startup the User and Device services re-publish everything they own
(consumers upsert, so this is idempotent), which repairs the other databases after a restore from a dump or a lost message.

**Queue or topic?** The readings use a plain *queue* (point-to-point): each reading must be processed by exactly one consumer.
The synchronization events use a *topic exchange* with one queue per consuming service (publish/subscribe): if all services
read one shared queue they would compete for the messages and each event would reach only one of them.

**Who may see what.** `GET /api/monitoring/devices/{deviceId}/hourly?date=yyyy-MM-dd&tz=Europe/Bucharest`
(24 values, kWh). The gateway lets a `CLIENT` call it; the Monitoring service then checks that the device is assigned to the
caller (`X-User-Id`, set by the gateway) and answers `403` otherwise. An `ADMIN` can read every device.

## Web sockets and load balancing (Assignment 3)

```
                                  ┌───────────────────────── Synchronization / Notification Broker (topic exchange sync.events) ─────────────────────────┐
 Browser ──ws:///ws──► Traefik ──► WebSocket service (N)  ◄─ notification.overconsumption ◄─ Monitoring replica k                                          │
   ▲  ▲                              │   ▲                                                                                                                │
   │  └──── alerts + chat ───────────┘   └──── chat.outbound ◄──────── Customer Support service (N) ◄──── chat.inbound ◄──── WebSocket service           │
   │                                                                      │ rules → LLM (HTTPS) → administrator                                              │
   │                                                                      └──► Support Database (chat history)                                               │
                                                                                                                                                           
 Simulator ─► [device-measurements] ─► Load Balancing Service ─ hash(device_id) ─► [ingest.queue.1] ─► Monitoring replica 1 ┐
                (Data Collection Broker)                                     └─► [ingest.queue.N] ─► Monitoring replica N ┴─► Monitoring Database
```

### Load Balancing Service

* It is the **single consumer** of `device-measurements`. For every reading it reads `device_id`, asks a **consistent hash ring**
  (SHA-256, 128 virtual nodes per replica, optional weights `LB_WEIGHTS`) which monitoring replica is responsible and forwards the
  message, unchanged, to the durable queue `ingest.queue.<k>`. The log shows `[lb] device … -> replica 2 (ingest.queue.2)` and, every 30 s,
  the number of messages forwarded per replica.
* Monitoring replica *k* consumes only `ingest.queue.k`. *k* is the Swarm **task slot** (`REPLICA_ID: "{{.Task.Slot}}"`), so it is
  unique, stable across restarts and needs no configuration per replica.
* **Why consistent hashing on the device id?** The same device always lands on the same replica, so the hourly total of a device is
  updated by exactly one consumer (no write conflicts on the shared database, readings of a device are processed in order and the
  overconsumption check never races). The virtual nodes give an even spread, and changing the number of replicas re-maps only ≈ 1/N of
  the devices (measured: 2 → 3 replicas moves 29.5 % of 20 000 devices; 2 replicas split 49 % / 51 %). Round-robin would spread load
  perfectly but would break these guarantees; a load-detection strategy would need feedback from the replicas.
* **Delivery guarantees:** the message is acknowledged on `device-measurements` only after it was handed to the broker for the ingest
  queue (at-least-once). A transient failure requeues it; a message without a valid `device_id` is dropped. A duplicate caused by a crash in between is harmless because
  the Monitoring service ignores a reading (device + timestamp) it already stored.
* **Scaling:** `MONITORING_REPLICAS` in `.env` is used both for the replicas of `monitoring-service` and for the number of ingest queues
  of the load balancer, so they always agree. To change it: edit `.env` and run `./deploy.sh` again.

### WebSocket Microservice (transport)

* Browsers open `ws(s)://<host>/ws` through Traefik (it proxies the HTTP upgrade). Raw WebSocket with a tiny JSON protocol
  (`AUTH`, `CHAT`, `PING` from the browser; `AUTH_OK`, `CHAT`, `NOTIFICATION`, `ERROR`, `PONG` from the server). STOMP was not needed:
  there is no topic/subscription model on the socket, the routing (who receives what) is done on the server.
* **Real-time notifications:** the Monitoring service publishes `notification.overconsumption` when the hourly total of a device
  crosses its maximum (one alert per device and hour). The WebSocket service delivers it to the **owner of the device and to every
  administrator**; the browser shows it as a toast without any refresh.
* **Chat transport:** `CHAT` frames become `chat.inbound` events for the Customer Support service; `chat.outbound` events from the
  Customer Support service are delivered to the addressed sessions.
* **Several replicas:** a user's browser may be connected to any replica. Every replica therefore owns a private, auto-delete queue bound to
  `chat.outbound` and `notification.*` (publish/subscribe, every replica gets every event) and delivers it only to the sessions it holds.

### Customer Support Microservice (application logic)

1. Every message of a client is stored and **forwarded to the administrators together with the user identifier** (`conversationId` = the
   client's user id) and echoed to the client's open tabs.
2. **Rule based support** (`rules/RuleEngine`, 19 rules: greeting, thanks, goodbye, human agent, forgotten password, account changes, adding
   a device, overconsumption alerts, maximum consumption, charts, missing data, update frequency, kWh, listing devices, billing, sign
   out, privacy, opening hours, help). Keyword / regular-expression matching on the normalised text, first match wins.
3. **AI-driven support:** if no rule matches, the last messages of the conversation and the question are sent to an LLM
   (`LLM_PROVIDER=gemini` or `openai` for any OpenAI-compatible API such as OpenAI, Mistral or the Hugging Face router; configured with `LLM_API_KEY`, `LLM_MODEL`,
   `LLM_BASE_URL`). The answer is shown in the chat as "AI Assistant". Without a key, or if the call fails, the client is told that an
   administrator was notified.
4. **Client ↔ administrator chat:** administrators see all conversations (Administration → *Support chat*, with unread badges) and reply in
   real time. While an administrator wrote in a conversation during the last `ADMIN_TAKEOVER_MINUTES` (5), the AI and the fallback stay silent so the
   bot does not talk over the human (rules still answer).
5. History is stored in the Support Database (`chat_messages`) and loaded over REST (`GET /api/support/messages`, admin:
   `GET /api/support/conversations[/{userId}/messages]`). The service keeps no state in memory, so every replica can serve every message.

### Security of the real-time part

* A browser cannot add an `Authorization` header to a WebSocket handshake, so Traefik's `forwardAuth` cannot protect `/ws`. Instead the
  **first frame must be `{"type":"AUTH","token":"<JWT>"}`**; the WebSocket service validates it with the Authorization Service
  (`/internal/token/validate`, not routed by the proxy: signature, expiry, user still exists, role read from the credential database). The token is **never put in the URL**
  (URLs end up in logs and history). Not authenticated within 10 s, or a bad token → the socket is closed with code 1008.
* A client can only write into **its own** conversation: the server ignores the `to` field of a client and uses the user id of the verified token.
  Only administrators may address a client. Chat REST endpoints are checked by the gateway (`AccessPolicy`) and by the service (`X-User-Role`).
* Limits: frames ≤ 8 KB, chat messages ≤ 1000 characters, 10 messages / 10 s per connection, idle connections are closed, allowed
  origins are configurable (`WS_ALLOWED_ORIGINS`). Messages are rendered as text by React (no HTML injection).
* Use `wss://` (TLS terminated by the proxy) outside a local demo; the front end picks `wss` automatically on `https`.

## Docker Swarm deployment

`docker-stack.yml` replaces the former `docker-compose.yml` and is deployed with `docker stack deploy` (`./deploy.sh`). Changes needed for Swarm:
overlay networks, Traefik **Swarm provider** (labels under `deploy.labels`, middleware `ems-auth@swarm`, Traefik pinned to a manager),
`deploy.replicas` and `restart_policy` (Swarm ignores `depends_on`/`container_name`: a service whose dependency is not ready yet simply restarts),
and images that are built beforehand because `docker stack deploy` does not build.

| Service | Replicas | Why |
|---|---|---|
| `monitoring-service` | `MONITORING_REPLICAS` (2) | load-balanced ingestion, one ingest queue per replica |
| `websocket-service` | `WEBSOCKET_REPLICAS` (2) | many concurrent connections; any replica can serve any user (fan-out through the broker) |
| `customer-support-service` | `SUPPORT_REPLICAS` (2) | stateless, competing consumers on `chat.customer-support.inbound` |
| `load-balancer-service` | 1 | single consumer of the data queue keeps the order and the routing decision in one place |
| everything else | 1 | |

With more than one node, pin the databases and brokers (volumes are node-local) with `deploy.placement.constraints`, or use a volume driver.

## Prerequisites

- Docker 24+ with Compose v2 (the only mandatory tool; the stack runs in Swarm mode, a single-node swarm is enough)
- About 6 GB of free RAM (ten JVM containers with the default replicas)
- For the simulator: JDK 21+ and Maven 3.9+ (or run the prebuilt jar)
- For local development without Docker: JDK 25, Maven 3.9+, Node 22

## Build and run

```bash
cp .env.example .env        # then edit: passwords, JWT_SECRET (>= 32 chars), ADMIN_PASSWORD, optionally LLM_API_KEY
./deploy.sh                 # Windows: .\deploy.ps1
docker stack services ems   # wait until every service shows its replicas, e.g. 2/2 (the first start takes a few minutes)
```

`deploy.sh` loads `.env`, runs `docker swarm init` if the node is not in a swarm yet, builds all images (`docker compose -f docker-stack.yml build`)
and runs `docker stack deploy -c docker-stack.yml ems`. Equivalent manual commands:

```bash
set -a; . ./.env; set +a
docker swarm init
docker compose -f docker-stack.yml build
docker stack deploy -c docker-stack.yml ems
```

Useful commands: `docker service logs -f ems_monitoring-service` (all replicas), `docker service logs -f ems_load-balancer-service`,
`docker service ps ems_monitoring-service` (which replica runs where), `docker service scale ems_websocket-service=3`,
`docker stack rm ems` (remove; delete the volumes with `docker volume prune` for a clean database).

| What | URL |
|---|---|
| Web application | <http://localhost/> |
| Traefik dashboard | <http://localhost:8090/> |
| Swagger – auth / users / devices / monitoring / support | <http://localhost/api/auth/swagger-ui.html>, `/api/users/…`, `/api/devices/…`, `/api/monitoring/…`, `/api/support/…` |
| RabbitMQ UI – synchronization broker | <http://localhost:15672/> (`SYNC_MQ_USER` / `SYNC_MQ_PASSWORD`) |
| RabbitMQ UI – data collection broker (see `device-measurements` and `ingest.queue.*`) | <http://localhost:15673/> (`DATA_MQ_USER` / `DATA_MQ_PASSWORD`) |

Sign in as `ADMIN_USERNAME` / `ADMIN_PASSWORD` from `.env`. The administrator is created a few seconds after startup,
once the Authorization Service is ready (the User service retries until then).

To call protected endpoints from Swagger UI: log in with `POST /api/auth/login`, copy the `token`, click **Authorize**
and paste it.

If port 80 or 8090 is taken, change `GATEWAY_PORT` / `TRAEFIK_DASHBOARD_PORT` in `.env`.

### Demo of Assignment 3

1. **Chat (rules):** register / sign in as a client (admin creates one under *Users*), open *Support chat* (bottom right) and write
   `hello`, `how do I see my devices?`, `what is an overconsumption alert?`, … — the bot answers at once.
2. **Chat (AI):** with `LLM_API_KEY` set, write something no rule covers (e.g. `Can I save energy at night?`) — the "AI Assistant" answers.
3. **Client ↔ administrator:** in another browser sign in as admin → *Administration → Support chat*: the conversation (with the client name and
   user id) is listed live; reply — the client sees it immediately.
4. **Load balancing:** create a device for the client with a small maximum (e.g. `0.1`), run the simulator (below) with several device ids and
   watch `docker service logs -f ems_load-balancer-service` (device → replica) and `docker service logs -f ems_monitoring-service`
   (`[replica 1]` / `[replica 2]` each handle their own devices). The RabbitMQ UI of the data broker shows `ingest.queue.1` and `.2`.
5. **Notification:** as soon as the hourly total of a device exceeds its maximum, a red alert toast appears for the owner and the administrator.

Automated check of the real-time part: `ADMIN_PASSWORD=… DATA_MQ_PASSWORD=… node docs/realtime-test.mjs` (Node 22). REST checks: `docs/smoke-test.sh`.

### Run the Device Data Simulator

```bash
cd device-simulator
mvn -B package                      # builds target/device-simulator.jar
java -jar target/device-simulator.jar
```

1. In the web application (admin) create a client and a device and assign the device to the client; copy the **device id**
   (Swagger UI of the device service, or the table in the admin page).
2. In the simulator window enter the broker (`localhost`, port `5672`, user/password = `DATA_MQ_USER` / `DATA_MQ_PASSWORD`
   from `.env`), paste one or more device ids (comma separated) and press **Start**.
   * *Seconds between readings* = 600 is real time (one reading every 10 minutes); use a small value (e.g. 5) for a fast demo.
   * *Send today's readings so far* generates all the 10-minute readings from 00:00 until now immediately, so the chart of
     today is already filled.
3. Watch the messages arrive: `docker service logs -f ems_load-balancer-service` and `docker service logs -f ems_monitoring-service`.
4. Sign in as the client and open the chart under *My devices* (pick a device and a day from the calendar).

Headless mode (no window): `java -jar target/device-simulator.jar --headless --devices <id1>,<id2> --password <DATA_MQ_PASSWORD> --interval 600 --backfill`

### Configuration (`.env`)

| Variable | Description |
|---|---|
| `GATEWAY_PORT`, `TRAEFIK_DASHBOARD_PORT` | published ports of the proxy |
| `AUTH_DB_*`, `USER_DB_*`, `DEVICE_DB_*`, `MONITORING_DB_*` | database name, user and password of each service |
| `SYNC_MQ_USER`, `SYNC_MQ_PASSWORD`, `SYNC_MQ_MANAGEMENT_PORT` | Synchronization Broker credentials and management UI port |
| `DATA_MQ_USER`, `DATA_MQ_PASSWORD`, `DATA_MQ_PORT`, `DATA_MQ_MANAGEMENT_PORT` | Data Collection Broker credentials, AMQP port (used by the simulator) and management UI port |
| `SUPPORT_DB_*` | database name, user and password of the Support Database |
| `MONITORING_REPLICAS`, `WEBSOCKET_REPLICAS`, `SUPPORT_REPLICAS` | Swarm replicas (`MONITORING_REPLICAS` also sets the number of ingest queues of the load balancer) |
| `LB_WEIGHTS` | optional relative weights of the monitoring replicas, e.g. `1,2` |
| `WS_ALLOWED_ORIGINS` | origins allowed to open a WebSocket (default `*`) |
| `LLM_PROVIDER`, `LLM_API_KEY`, `LLM_MODEL`, `LLM_BASE_URL` | AI-driven support (`gemini` or `openai`-compatible); empty key = AI disabled |
| `JWT_SECRET` | HS256 signing key, at least 32 characters |
| `JWT_EXPIRATION_MINUTES` | token lifetime (default 60) |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | bootstrap administrator (password at least 6 characters) |

`.env` is git-ignored; never commit real secrets.

### Frontend development

```bash
./deploy.sh                         # backend through the proxy on :80
cd frontend && npm install && npm run dev    # http://localhost:5173, /api is proxied to the gateway
```

## REST API (summary – full documentation in Swagger)

| Method | Path | Description | Role |
|---|---|---|---|
| POST | `/api/auth/login` | log in, returns JWT | public |
| POST | `/api/auth/register` | create a client account | public |
| GET | `/api/users` | list users | ADMIN |
| GET | `/api/users/{id}` | get a user | ADMIN, owner |
| POST | `/api/users` | create a user | ADMIN |
| PUT | `/api/users/{id}` | update a user (password optional) | ADMIN |
| DELETE | `/api/users/{id}` | delete a user, unassigns their devices | ADMIN |
| GET | `/api/devices` | list devices | ADMIN |
| GET | `/api/devices/{id}` | get a device | ADMIN |
| GET | `/api/devices/user/{userId}` | devices of a user | ADMIN, owner |
| POST | `/api/devices` | create a device | ADMIN |
| PUT | `/api/devices/{id}` | update a device | ADMIN |
| DELETE | `/api/devices/{id}` | delete a device | ADMIN |
| PUT | `/api/devices/{id}/user` | assign a device to a user `{ "userId": "..." }` | ADMIN |
| DELETE | `/api/devices/{id}/user` | remove the assignment | ADMIN |
| GET | `/api/monitoring/devices/{id}/hourly?date=&tz=` | hourly consumption (kWh) of a device for one day | ADMIN, owner of the device |
| GET | `/api/support/messages` | own chat history (last 200 messages) | ADMIN, CLIENT |
| GET | `/api/support/conversations` | all conversations, most recent first | ADMIN |
| GET | `/api/support/conversations/{userId}/messages` | chat history of one client | ADMIN |
| WS | `/ws` | real-time channel: first frame `{"type":"AUTH","token":…}`, then chat and notifications | authenticated by the first frame |

Errors have the form `{ timestamp, status, error, message, details }` (`400` validation, `401`, `403`, `404`,
`409` duplicate username, `503` another service is down).

Data model: **user** – id (UUID), username, password (BCrypt), name, email, role; **device** – id (UUID), name,
description, maximum consumption (kWh), owner user id (nullable); **credential** – user id, username, password hash, role.
Local copies filled by the synchronization queue: **user_refs** (Device DB), **device_refs** (Monitoring DB). Monitoring DB:
**measurements** (raw 10-minute readings) and **hourly_consumption** (device, full hour, total kWh). Support DB: **chat_messages** (id, conversation = client user id, sender, role, text, time).

## Testing

With the stack running, `ADMIN_PASSWORD=<value from .env> ./docs/smoke-test.sh` checks the whole flow through the
proxy: 401 without token, login, admin CRUD and assignment, client restrictions (200 for own devices, 403 otherwise),
and that a deleted user's token stops working. It also publishes one reading through the Data Collection Broker
(management API) and checks that the client sees it in the hourly consumption (`DATA_MQ_PASSWORD` must be set too).

## Database dumps

`docs/auth_db_dump.sql`, `docs/user_db_dump.sql`, `docs/device_db_dump.sql`, `docs/monitoring_db_dump.sql`, `docs/support_db_dump.sql`. Regenerate them from the running
containers with `./docs/export-db-dumps.sh`. `support_db_dump.sql` is the schema only (Hibernate creates the table); re-export it once it contains chat messages.

## Repository layout

```
auth-service/      Authorization Service (login, register, JWT, gateway validation)
user-service/      User Management microservice
device-service/    Device Management microservice
monitoring-service/ Monitoring microservice (replicated ingest consumer, hourly totals, overconsumption alerts)
load-balancer-service/ Load Balancing Service (consistent hashing -> ingest queues)
websocket-service/ WebSocket microservice (real-time transport)
customer-support-service/ Customer Support microservice (rules, AI, administrator chat, history)
device-simulator/  Device Data Simulator (desktop application, message producer)
frontend/          React web client + nginx
docs/              deployment diagram, DB dumps, smoke test, real-time test
docker-stack.yml    Docker Swarm stack: Traefik + services (with replicas) + databases + brokers
deploy.sh / .ps1    build the images and deploy the stack
.env.example       configuration template
```

## Evaluation notes (short answers)

**Load balancing.** Spreading work over several identical replicas. Strategies: round-robin, least-loaded (needs feedback), weighted, hash based.
Here a *consistent hash on the device id* is used because the work is stateful per device (hourly totals): the device is sticky to a replica, the spread is even
thanks to virtual nodes and adding/removing a replica moves only ≈ 1/N of the devices. The balancer is a queue-to-queue router, not a network proxy: replicas consume from their own queue (competing consumers on one queue would
be round-robin and lose the stickiness). Traefik additionally load-balances the HTTP/WebSocket traffic to the replicas of each service.

**Docker Swarm.** Docker's native orchestrator: a *service* is a desired state (image, replicas, networks); *tasks* are its containers, scheduled on nodes and restarted when
they fail; the *routing mesh* publishes ports on every node; *overlay networks* connect containers on different nodes; a service name resolves to a virtual IP that balances over its tasks;
`docker stack deploy` creates all services from one file. Task templates (`{{.Task.Slot}}`) give each replica its identity. `docker service scale` changes the replicas at runtime.

**Sockets / WebSockets.** A socket is the endpoint of a connection (TCP). HTTP is request/response and the server cannot push; a WebSocket starts as an HTTP request with
`Upgrade: websocket`, after which the same TCP connection carries full-duplex frames with low overhead, so the server can push alerts and chat messages immediately (alternatives: polling,
long polling, Server-Sent Events). Because connections are stateful, replicas have to share events through a broker (fan-out), and idle connections need a keep-alive (PING).

**Security in web applications.** JWT (signed HS256, expiry) validated at the gateway for REST and by the first WebSocket frame for `/ws` (token not in the URL); role-based access rules
in the gateway and again inside the services; ownership checks; BCrypt password hashes; only the proxy is published, databases and the internal endpoints (`/internal/**`) are unreachable from outside; each
database on its own network; input validation and limits (frame size, rate limit); output encoding by React against XSS; configurable WebSocket origins; secrets from the environment, not from the repository;
TLS (`wss`/`https`) in production.
