/*
 * Minimal STOMP 1.2 client over a native WebSocket (no external library, so it works on a phone
 * with no internet). It does exactly what this project needs: CONNECT with a JWT, SUBSCRIBE, SEND,
 * heartbeats in both directions, and automatic reconnect with exponential backoff and
 * a callback so the app can re-subscribe and re-sync.
 */
class StompLite {
  constructor(url, handlers) {
    this.url = url;
    this.h = handlers || {};            // onConnected, onDisconnected, onError(message)
    this.subs = new Map();              // id -> { destination, callback }
    this.nextId = 1;
    this.ws = null;
    this.connected = false;
    this.wantConnected = false;
    this.token = null;
    this.attempt = 0;
    this.lastRead = 0;
    this.timers = {};
  }

  connect(token) {
    this.token = token;
    this.wantConnected = true;
    this._open();
  }

  disconnect() {
    this.wantConnected = false;
    this._clearTimers();
    if (this.ws) { try { this.ws.close(); } catch (e) { /* ignore */ } }
    this.ws = null;
    this.connected = false;
  }

  subscribe(destination, callback) {
    const id = 'sub-' + this.nextId++;
    this.subs.set(id, { destination, callback });
    if (this.connected) this._sendSubscribe(id, destination);
    return id;
  }

  unsubscribeAll() {
    if (this.connected) {
      for (const id of this.subs.keys()) this._frame('UNSUBSCRIBE', { id });
    }
    this.subs.clear();
  }

  send(destination, body) {
    if (!this.connected) return false;
    this._frame('SEND', { destination, 'content-type': 'application/json' }, JSON.stringify(body));
    return true;
  }

  // ---- internals ----------------------------------------------------------------------------

  _open() {
    this._clearTimers();
    let ws;
    try { ws = new WebSocket(this.url, ['v12.stomp']); } catch (e) { this._scheduleReconnect(); return; }
    this.ws = ws;
    ws.onopen = () => {
      this._raw(this._encode('CONNECT', {
        'accept-version': '1.2',
        'heart-beat': '10000,10000',
        'Authorization': 'Bearer ' + this.token
      }));
    };
    ws.onmessage = (ev) => this._onData(typeof ev.data === 'string' ? ev.data : '');
    ws.onclose = () => this._onClosed();
    ws.onerror = () => { /* onclose follows */ };
  }

  _onData(data) {
    this.lastRead = Date.now();
    if (data.replace(/\n/g, '') === '') return;     // heartbeat
    const frame = this._decode(data);
    if (!frame) return;
    switch (frame.command) {
      case 'CONNECTED':
        this.connected = true;
        this.attempt = 0;
        this._startHeartbeats();
        this.subs.clear();                 // subscriptions are NOT restored here: the owner re-subscribes in onConnected
        if (this.h.onConnected) this.h.onConnected();
        break;
      case 'MESSAGE': {
        const s = this.subs.get(frame.headers['subscription']);
        if (s) { try { s.callback(frame.body, frame.headers); } catch (e) { console.error(e); } }
        break;
      }
      case 'ERROR':
        if (this.h.onError) this.h.onError(frame.headers['message'] || frame.body || 'STOMP error');
        break;
      default:
        break;
    }
  }

  _onClosed() {
    const wasConnected = this.connected;
    this.connected = false;
    this._clearTimers();
    if (wasConnected && this.h.onDisconnected) this.h.onDisconnected();
    if (this.wantConnected) this._scheduleReconnect();
  }

  _scheduleReconnect() {
    if (!this.wantConnected) return;
    const base = Math.min(15000, 1000 * Math.pow(2, this.attempt++));
    const delay = base / 2 + Math.random() * base / 2;     // jitter: avoid reconnect storms
    this.timers.reconnect = setTimeout(() => this._open(), delay);
    if (this.h.onReconnecting) this.h.onReconnecting(Math.round(delay));
  }

  _startHeartbeats() {
    this.lastRead = Date.now();
    this.timers.beat = setInterval(() => { if (this.ws && this.ws.readyState === 1) this.ws.send('\n'); }, 5000);
    this.timers.watch = setInterval(() => {
      if (Date.now() - this.lastRead > 30000 && this.ws) {      // server silent: connection is dead
        try { this.ws.close(); } catch (e) { /* ignore */ }
      }
    }, 5000);
  }

  _clearTimers() {
    for (const k of Object.keys(this.timers)) { clearTimeout(this.timers[k]); clearInterval(this.timers[k]); }
    this.timers = {};
  }

  _sendSubscribe(id, destination) { this._frame('SUBSCRIBE', { id, destination, ack: 'auto' }); }

  _frame(command, headers, body) { this._raw(this._encode(command, headers, body)); }

  _raw(text) { if (this.ws && this.ws.readyState === 1) this.ws.send(text); }

  _encode(command, headers, body) {
    const esc = (v) => String(v).replace(/\\/g, '\\\\').replace(/\r/g, '\\r').replace(/\n/g, '\\n').replace(/:/g, '\\c');
    let out = command + '\n';
    for (const k of Object.keys(headers || {})) {
      out += (command === 'CONNECT' ? k + ':' + headers[k] : esc(k) + ':' + esc(headers[k])) + '\n';
    }
    return out + '\n' + (body || '') + '\u0000';
  }

  _decode(text) {
    text = text.replace(/^\n+/, '');
    const end = text.indexOf('\u0000');
    if (end >= 0) text = text.substring(0, end);
    const split = text.indexOf('\n\n');
    const head = split >= 0 ? text.substring(0, split) : text;
    const body = split >= 0 ? text.substring(split + 2) : '';
    const lines = head.split('\n');
    const command = lines.shift();
    if (!command) return null;
    const unesc = (v) => v.replace(/\\c/g, ':').replace(/\\n/g, '\n').replace(/\\r/g, '\r').replace(/\\\\/g, '\\');
    const headers = {};
    for (const line of lines) {
      const i = line.indexOf(':');
      if (i < 0) continue;
      const k = unesc(line.substring(0, i));
      if (!(k in headers)) headers[k] = unesc(line.substring(i + 1));   // first occurrence wins (STOMP spec)
    }
    return { command, headers, body };
  }
}
