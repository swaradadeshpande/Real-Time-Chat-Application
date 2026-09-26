# Chat App — Milestone 1: Threaded Server

A multi-room chat server built on raw TCP sockets with a hand-rolled wire
protocol, backed by MySQL. No chat framework, no Socket.IO, no ORM — every
byte on the wire and every SQL query is written by hand, on purpose.

This is Milestone 1 of a two-part build: a thread-per-connection server that
gets the protocol, concurrency, and data model right first. Milestone 2
rewrites only the connection-handling layer with Java NIO (`Selector`,
non-blocking channels) and benchmarks it against this version.

## What this project demonstrates

| Area | Where |
|---|---|
| Socket programming | `Frame.java` — length-prefixed framing over raw `Socket`/`ServerSocket`, not a WebSocket/Socket.IO library |
| Concurrency | `ChatServer.java` — thread-per-connection via a bounded `ExecutorService`; `SessionManager`/`RoomRegistry` use `ConcurrentHashMap`/`CopyOnWriteArraySet` instead of global locks |
| Data structures | hashmap for session lookup, set for room fan-out, queue-like buffered I/O per connection |
| DBMS — schema design | `schema.sql` — normalized `users` / `rooms` / `memberships` / `messages` with foreign keys |
| DBMS — indexing | composite index `(room_id, created_at)` backs the recent-history query; see `MessageDao.recentMessages` |
| DBMS — transactions | `RoomDao.joinRoom` wraps the "add member + stamp last_seen" logic in an explicit commit/rollback transaction |
| DBMS — concurrency control | `UserDao`/`RoomDao` find-or-create handles the race between two threads inserting the same new row, via the UNIQUE constraint and a catch-and-retry |
| Browser networking | `WebSocketBridge.java` — a from-scratch RFC 6455 WebSocket handshake (SHA-1 + Base64 accept key) and frame parser/writer, with no WebSocket library |

## Architecture

```
                    ┌─────────────────────────────────────────┐
                    │              ChatServer                 │
                    │  ServerSocket.accept() loop (1 thread)   │
                    └───────────────┬───────────────────────────┘
                                    │ submits each accepted socket to
                                    ▼
                    ┌─────────────────────────────────────────┐
                    │      Fixed Thread Pool (N threads)       │
                    │  each thread runs one ClientHandler      │
                    └──────┬───────────────┬──────────────────┘
                           │               │
                  ┌────────▼──────┐ ┌──────▼─────────┐
                  │ ClientHandler │ │ ClientHandler   │   ... one per
                  │ (connection A)│ │ (connection B)  │       live socket
                  └───────┬───────┘ └────────┬────────┘
                          │                  │
             reads/writes │                  │ reads/writes
              length-prefixed frames (Frame.java)
                          │                  │
                  ┌───────▼──────────────────▼────────┐
                  │   SessionManager (username→handler)│
                  │   RoomRegistry (room→handler set)  │   in-memory, live-connection state
                  └───────┬──────────────────┬────────┘
                          │                  │
                  ┌───────▼──────────────────▼────────┐
                  │ UserDao / RoomDao / MessageDao     │
                  │        (HikariCP pool)             │
                  └───────┬─────────────────────────────┘
                          ▼
                    ┌───────────┐
                    │   MySQL   │  users, rooms, memberships, messages
                    └───────────┘
```

Optionally, a browser talks to the same server through a small adapter that
translates WebSocket frames to and from the raw TCP protocol above — see
[Web UI](#web-ui).

```
  Browser              WebSocketBridge                ChatServer
┌──────────┐  WebSocket   ┌──────────────┐   raw TCP    ┌──────────┐
│  app.js  │◄────────────►│ handshake +  │◄────────────►│  (same   │
│          │   text frames│ frame        │  Frame.java  │  server  │
└──────────┘              │ translation  │              │  as above)│
                           └──────────────┘              └──────────┘
```

## Tech stack

- **Java 17** (records, switch expressions, text blocks)
- **MySQL 8+** (InnoDB) for durable storage
- **HikariCP** for connection pooling
- **Maven** for the build
- Raw `java.net.Socket` / `ServerSocket` — no networking library
- Raw JDBC (`PreparedStatement`) — no ORM

## Prerequisites

- JDK 17 or newer
- Maven 3.8+
- A running MySQL 8+ instance you can create a database on

## Setup

**1. Create the schema:**

```bash
mysql -u root -p < schema.sql
```

This creates the `chatapp` database and its four tables.

**2. Configure the connection** (environment variables, all optional — defaults shown):

```bash
export CHAT_SERVER_PORT=5050
export CHAT_DB_URL="jdbc:mysql://localhost:3306/chatapp"
export CHAT_DB_USER=root
export CHAT_DB_PASSWORD=your_password_here
export CHAT_THREAD_POOL_SIZE=200
```

**3. Build:**

```bash
mvn package
```

This produces `target/chat-app.jar`, a fat jar with the MySQL driver and
HikariCP bundled in.

## Running

**Start the server:**

```bash
java -jar target/chat-app.jar
# or:  ./scripts/run-server.sh
```

**Connect a client** (open a new terminal per client to simulate multiple users):

```bash
java -cp target/chat-app.jar com.chatapp.client.ChatClient
# or:  ./scripts/run-client.sh [host] [port]
```

**Example session**, once connected:

```
Connected to localhost:5050
Commands: /login <name>   /join <room>   /history [room] [limit]   /quit
Anything else you type is sent as a message to your current room.

/login swarada
-- ok: LOGIN swarada
/join general
-- joined #general (1 online)
-- loaded 0 message(s) from #general
hey, anyone around?
[14:02:11] #general swarada: hey, anyone around?
```

Open a second terminal, run another client, `/login` with a different
username, and `/join general` — messages sent from either client show up in
both, and `/history general` replays what's already been said.

## Protocol reference

Every message on the wire is a **frame**: a 4-byte big-endian length prefix
followed by that many UTF-8 bytes (see `Frame.java`). The payload inside a
frame is `|`-delimited text.

**Client → Server**

| Command | Format | Notes |
|---|---|---|
| Login | `LOGIN\|<username>` | must be first; username must not already be connected |
| Join room | `JOIN\|<room>` | creates the room if it doesn't exist; leaves the previous room if any |
| Send message | `MSG\|<room>\|<text>` | `<text>` may itself contain `\|` — it's the last field, so it's never split |
| Fetch history | `HISTORY\|[room]\|[limit]` | room defaults to the current room; limit defaults to 50, capped at 200 |
| Disconnect | `QUIT` | |

**Server → Client**

| Response | Format |
|---|---|
| Ack | `OK\|LOGIN\|<username>` |
| Error | `ERR\|<CODE>\|<message>` |
| Joined | `JOINED\|<room>\|<memberCount>` |
| Chat message | `MSG\|<room>\|<sender>\|<epochMillis>\|<text>` |
| End of history batch | `HISTORY_END\|<room>\|<count>` |
| Presence notice | `SYSTEM\|<text>` |

## Web UI

A browser can't open the raw TCP socket `ChatServer` speaks on — sockets
below the WebSocket API aren't reachable from JavaScript at all. `WebSocketBridge`
solves that with a small adapter process: it terminates a WebSocket
connection from the browser, and relays the exact same `|`-delimited
protocol text over a plain TCP connection to `ChatServer`, using the same
`Frame` class the terminal client uses. It has no chat logic of its own —
it doesn't know what `LOGIN` or `JOIN` mean, it just moves text between two
transports. `ChatServer` remains the actual project; the bridge and the UI
are presentation on top of it.

**Running it** (in addition to the server from the steps above):

```bash
java -cp target/chat-app.jar com.chatapp.bridge.WebSocketBridge
```

No extra build step — `mvn package` already bundles the bridge class and
the UI files (`index.html`, `style.css`, `app.js`, under
`src/main/resources/web/`) into the same jar. Then open:

```
http://localhost:8081
```

Configuration (env vars, defaults shown — the defaults already match
`ChatServer`'s own defaults, so you usually won't need to set these):

```bash
export BRIDGE_PORT=8081          # what the browser connects to
export CHAT_TCP_HOST=localhost   # where ChatServer is running
export CHAT_TCP_PORT=5050        # ChatServer's port
```

**How a message actually gets from the browser to MySQL:** `app.js` opens
`new WebSocket(".../ws")` and sends the same command strings the terminal
client sends (`LOGIN|name`, `JOIN|room`, `MSG|room|text`, ...) as WebSocket
text frames. `WebSocketBridge` unwraps each frame's payload and writes it
as a length-prefixed `Frame` to its own TCP connection to `ChatServer` —
which is indistinguishable, from `ChatServer`'s point of view, from a
terminal client. Responses flow back the same way in reverse. The frontend
never talks to MySQL, and `ChatServer`/the DAOs never know a browser is
involved.

**UI design notes:** the interface leans into what this project actually
is — a hand-built wire protocol — rather than imitating a generic chat app.
Timestamps, sender names, and system notices render in a monospace face
(protocol/metadata), while message text itself renders in a separate sans
face (human content); that split is intentional, not decorative. There are
no chat bubbles — messages are laid out like a log, with a left border
accent (amber for your own messages, neutral for others') doing the work
bubbles usually do.

**Known simplification:** `WebSocketBridge`'s frame reader assumes every
WebSocket message arrives unfragmented (`FIN=1`), which is how real
browsers send anything this protocol produces (short text messages via a
single `ws.send(...)` call). A message split across WebSocket continuation
frames would be silently dropped rather than reassembled — noted in the
code where it matters, and not worth the extra complexity for what this
project sends.

## Design decisions

- **Why raw sockets instead of Socket.IO/WebSockets:** the point of this
  project is demonstrating socket programming, not consuming a library that
  already does it. Framing, connection lifecycle, and broadcast fan-out are
  all hand-written.
- **Why length-prefixed framing instead of newline-delimited:** newline
  splitting breaks the moment a message legitimately contains a newline (or
  gets fragmented mid-write across TCP packets). A length prefix is
  unambiguous regardless of content.
- **Why thread-per-connection here:** it's the simplest correct concurrency
  model, and the right starting point before optimizing. Milestone 2
  replaces this with a `Selector`-based event loop and compares max
  concurrent connections and latency under load between the two.
- **Why JDBC instead of an ORM:** the DBMS learning goal is writing and
  understanding the SQL and transaction boundaries directly, not delegating
  them to Hibernate.
- **Why an explicit transaction in `RoomDao.joinRoom`:** the membership
  upsert and the `last_seen` timestamp update need to succeed or fail
  together — wrapping them in one commit/rollback boundary is what makes
  that atomic, even though today it's a single SQL statement. It's also the
  natural place to add more steps later (e.g., a welcome-message insert)
  without breaking atomicity.
- **Why `CopyOnWriteArraySet` for room membership:** broadcasts (reads)
  happen far more often than joins/leaves (writes) in a chat room, so a
  copy-on-write structure trades a small write cost for lock-free,
  safe iteration on every single broadcast.
- **Why synchronize `Frame.write`:** a client's own handler thread and a
  broadcast from another client's thread can both try to write to the same
  socket at nearly the same instant. Without synchronizing on the output
  stream, their bytes could interleave mid-frame and corrupt the stream for
  every subsequent message.

## Known limitations (by design, for Milestone 1)

- No authentication — `/login` accepts any unclaimed username.
- No TLS — traffic is plaintext, fine for a local/learning setup.
- No message editing or deletion.
- `UserDao.findOrCreate`/`RoomDao.findOrCreate` re-query on every message
  rather than caching the resolved IDs on the connection — an easy
  follow-up optimization once correctness is settled.
- No horizontal scaling — this is a single process; a second server
  instance wouldn't share room state without a message broker between them.

## What's next: Milestone 2

- Replace the thread-per-connection model with `java.nio.channels.Selector`
  and non-blocking `SocketChannel`s.
- Benchmark both versions: max concurrent connections before latency
  degrades, and throughput at 100 / 500 / 1000 simulated clients.
- Optional stretch: a heap-based typing-indicator timeout, JWT-based auth,
  TLS.

## Project structure

```
chatapp/
├── pom.xml
├── schema.sql
├── README.md
├── scripts/
│   ├── run-server.sh
│   ├── run-client.sh
│   └── windows/             # PowerShell equivalents (no Maven required)
│       ├── compile.ps1
│       ├── run-server.ps1
│       └── run-client.ps1
└── src/main/
    ├── java/com/chatapp/
    │   ├── common/
    │   │   ├── Frame.java          # length-prefixed framing (shared by server & client)
    │   │   └── ChatMessage.java    # message DTO
    │   ├── db/
    │   │   ├── Database.java       # HikariCP pool init
    │   │   ├── UserDao.java
    │   │   ├── RoomDao.java
    │   │   └── MessageDao.java
    │   ├── server/
    │   │   ├── ChatServer.java     # entry point, accept loop, thread pool
    │   │   ├── ClientHandler.java  # per-connection protocol handling
    │   │   ├── SessionManager.java # username -> handler
    │   │   └── RoomRegistry.java   # room -> subscribed handlers
    │   ├── client/
    │   │   └── ChatClient.java     # terminal client
    │   └── bridge/
    │       └── WebSocketBridge.java # WebSocket <-> TCP adapter + static file server
    └── resources/web/              # the browser UI (bundled into the jar automatically)
        ├── index.html
        ├── style.css
        └── app.js
```
