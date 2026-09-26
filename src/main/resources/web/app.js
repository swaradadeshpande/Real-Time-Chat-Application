/**
 * Speaks the exact same '|'-delimited protocol the terminal client and
 * ChatServer.ClientHandler use (see the README's Protocol reference) —
 * this file has no chat logic of its own beyond parsing and rendering
 * those frames. WebSocketBridge on the server side is what translates
 * these WebSocket text frames to and from the raw TCP frames ChatServer
 * actually speaks.
 */
(() => {
  const connectScreen = document.getElementById('connect-screen');
  const chatScreen = document.getElementById('chat-screen');
  const connectForm = document.getElementById('connect-form');
  const usernameInput = document.getElementById('username-input');
  const roomInput = document.getElementById('room-input');
  const connectBtn = document.getElementById('connect-btn');
  const connectStatus = document.getElementById('connect-status');

  const roomLabel = document.getElementById('room-label');
  const connDot = document.getElementById('conn-dot');
  const connText = document.getElementById('conn-text');
  const memberCount = document.getElementById('member-count');
  const leaveBtn = document.getElementById('leave-btn');
  const log = document.getElementById('log');
  const messageForm = document.getElementById('message-form');
  const messageInput = document.getElementById('message-input');

  let ws = null;
  let username = null;
  let pendingRoom = null;   // room we've asked to join but haven't been confirmed into yet
  let currentRoom = null;   // room we're confirmed into

  function wsUrl() {
    const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
    return `${proto}//${location.host}/ws`;
  }

  function setConnectStatus(text, tone) {
    connectStatus.textContent = text;
    if (tone) {
      connectStatus.setAttribute('data-tone', tone);
    } else {
      connectStatus.removeAttribute('data-tone');
    }
  }

  // ---------------- Connect flow ----------------

  connectForm.addEventListener('submit', (e) => {
    e.preventDefault();
    const nameValue = usernameInput.value.trim();
    const roomValue = roomInput.value.trim();
    if (!nameValue || !roomValue) return;

    username = nameValue;
    pendingRoom = roomValue;

    connectBtn.disabled = true;
    setConnectStatus('connecting...', null);

    ws = new WebSocket(wsUrl());

    ws.addEventListener('open', () => {
      setConnectStatus('handshake ok, logging in...', null);
      send(`LOGIN|${username}`);
    });

    ws.addEventListener('message', (event) => handleFrame(event.data));

    ws.addEventListener('close', () => {
      if (chatScreen.hidden) {
        // failed before we ever reached the chat screen
        connectBtn.disabled = false;
        setConnectStatus('connection closed before login completed', 'error');
      } else {
        markDisconnected();
      }
    });

    ws.addEventListener('error', () => {
      setConnectStatus('could not reach the bridge — is it running?', 'error');
    });
  });

  // ---------------- Outgoing ----------------

  function send(payload) {
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(payload);
    }
  }

  messageForm.addEventListener('submit', (e) => {
    e.preventDefault();
    const text = messageInput.value;
    if (!text.trim()) return;

    if (text.startsWith('/join ')) {
      pendingRoom = text.slice(6).trim();
      send(`JOIN|${pendingRoom}`);
    } else if (text.startsWith('/history')) {
      const rest = text.slice(8).trim();
      send(`HISTORY|${rest || currentRoom}`);
    } else if (currentRoom) {
      send(`MSG|${currentRoom}|${text}`);
    }
    messageInput.value = '';
  });

  leaveBtn.addEventListener('click', () => {
    send('QUIT');
    if (ws) ws.close();
    returnToConnectScreen();
  });

  // ---------------- Incoming ----------------

  function handleFrame(raw) {
    const parts = raw.split('|');
    const type = parts[0];

    switch (type) {
      case 'OK':
        if (parts[1] === 'LOGIN') {
          send(`JOIN|${pendingRoom}`);
        }
        break;

      case 'ERR':
        handleError(parts[1], parts.slice(2).join('|'));
        break;

      case 'JOINED':
        enterRoom(parts[1], parts[2]);
        break;

      case 'MSG': {
        const room = parts[1];
        const sender = parts[2];
        const ts = parseInt(parts[3], 10);
        const text = parts.slice(4).join('|');
        appendMessage(sender, ts, text);
        break;
      }

      case 'HISTORY_END':
        log.scrollTop = log.scrollHeight;
        break;

      case 'SYSTEM':
        appendSystem(parts.slice(1).join('|'));
        break;

      default:
        console.warn('unrecognized frame:', raw);
    }
  }

  function handleError(code, message) {
    if (chatScreen.hidden) {
      connectBtn.disabled = false;
      setConnectStatus(`${code}: ${message}`, 'error');
      if (ws) ws.close();
    } else {
      appendError(`${code}: ${message}`);
    }
  }

  // ---------------- Screen transitions ----------------

  function enterRoom(room, count) {
    const isFirstJoin = chatScreen.hidden;
    currentRoom = room;
    roomLabel.textContent = `#${room}`;
    memberCount.textContent = `${count} online`;

    if (isFirstJoin) {
      connectScreen.hidden = true;
      chatScreen.hidden = false;
      messageInput.focus();
    } else {
      // switched rooms via /join — history for the new room follows this frame
      log.innerHTML = '';
    }
  }

  function returnToConnectScreen() {
    ws = null;
    username = null;
    currentRoom = null;
    pendingRoom = null;
    log.innerHTML = '';
    chatScreen.hidden = true;
    connectScreen.hidden = false;
    connectBtn.disabled = false;
    setConnectStatus('', null);
    usernameInput.value = '';
    roomInput.value = '';
  }

  function markDisconnected() {
    connDot.setAttribute('data-state', 'down');
    connText.textContent = 'disconnected';
    appendSystem('connection to server lost');
  }

  // ---------------- Rendering ----------------

  function appendMessage(sender, timestampMillis, text) {
    const row = document.createElement('div');
    row.className = 'msg';
    row.dataset.own = String(sender === username);

    const meta = document.createElement('div');
    meta.className = 'msg__meta';

    const senderSpan = document.createElement('span');
    senderSpan.className = 'msg__sender';
    senderSpan.textContent = sender;

    meta.append(formatTime(timestampMillis) + '  ', senderSpan);

    const body = document.createElement('div');
    body.className = 'msg__body';
    body.textContent = text;

    row.append(meta, body);
    log.appendChild(row);
    log.scrollTop = log.scrollHeight;
  }

  function appendSystem(text) {
    const row = document.createElement('div');
    row.className = 'log-system';
    row.textContent = `-- ${text} --`;
    log.appendChild(row);
    log.scrollTop = log.scrollHeight;
  }

  function appendError(text) {
    const row = document.createElement('div');
    row.className = 'log-error';
    row.textContent = `error: ${text}`;
    log.appendChild(row);
    log.scrollTop = log.scrollHeight;
  }

  function formatTime(millis) {
    const d = new Date(millis);
    const pad = (n) => String(n).padStart(2, '0');
    return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
  }
})();
