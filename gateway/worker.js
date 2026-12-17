const ROOM_NAME = "tuff-smp";

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/health") {
      return Response.json({ ok: true, service: "Tuff Voice gateway" });
    }
    if (url.pathname === "/server") {
      const expected = env.SERVER_SECRET;
      const supplied = request.headers.get("Authorization") || "";
      if (!expected || supplied !== "Bearer " + expected) {
        return new Response("Unauthorized", { status: 401 });
      }
    } else if (url.pathname !== "/connect") {
      return new Response("Not found", { status: 404 });
    }

    if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") {
      return new Response("WebSocket upgrade required", { status: 426 });
    }

    const id = env.VOICE_ROOM.idFromName(ROOM_NAME);
    return env.VOICE_ROOM.get(id).fetch(request);
  }
};

export class VoiceRoom {
  constructor(state, env) {
    this.state = state;
    this.env = env;
  }

  async fetch(request) {
    const url = new URL(request.url);
    const role = url.pathname === "/server" ? "server" : "client";
    let attachment = { role };

    if (role === "client") {
      const code = (url.searchParams.get("code") || "").trim();
      if (!(code === "32342" || /^\\d{6}$/.test(code))) return new Response("Invalid pairing code", { status: 400 });
      const clientIp = request.headers.get("CF-Connecting-IP") || "unknown";
      const rateKey = "attempts:" + clientIp;
      const now = Date.now();
      const attempts = await this.state.storage.get(rateKey);
      if (attempts && attempts.resetAt > now && attempts.count >= 10) {
        return new Response("Too many invalid pairing attempts. Try again in a minute.", {
          status: 429,
          headers: { "Retry-After": String(Math.ceil((attempts.resetAt - now) / 1000)) }
        });
      }
      const record = await this.state.storage.get("pair:" + code);
      if (!record || record.expiresAt < now) {
        const next = attempts && attempts.resetAt > now
          ? { count: attempts.count + 1, resetAt: attempts.resetAt }
          : { count: 1, resetAt: now + 60_000 };
        await this.state.storage.put(rateKey, next);
        await this.state.storage.setAlarm(now + 60_000);
        await this.state.storage.delete("pair:" + code);
        return new Response("Pairing code expired or invalid", { status: 410 });
      }
      await this.state.storage.delete("pair:" + code);
      await this.state.storage.delete(rateKey);
      attachment.uuid = record.uuid;
    }

    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    this.state.acceptWebSocket(server, [role]);
    server.serializeAttachment(attachment);
    server.send(JSON.stringify({ type: "ready", role, uuid: attachment.uuid || null }));
    if (role === "client") {
      const backend = this.state.getWebSockets("server")[0];
      if (backend) {
        try { backend.send(JSON.stringify({ type: "client-connected", uuid: attachment.uuid })); } catch {}
      }
    }
    return new Response(null, { status: 101, webSocket: client });
  }

  async alarm() {
    const now = Date.now();
    const entries = await this.state.storage.list({ prefix: "attempts:" });
    let nextAlarm = null;
    for (const [key, value] of entries) {
      if (!value || value.resetAt <= now) {
        await this.state.storage.delete(key);
      } else if (nextAlarm === null || value.resetAt < nextAlarm) {
        nextAlarm = value.resetAt;
      }
    }
    if (nextAlarm !== null) await this.state.storage.setAlarm(nextAlarm);
  }

  async webSocketMessage(socket, message) {
    const attachment = socket.deserializeAttachment() || {};
    if (attachment.role === "server") {
      if (typeof message === "string") {
        let data;
        try { data = JSON.parse(message); } catch { return; }
        if (data.type === "pair" && typeof data.code === "string" &&
            (data.code === "32342" || /^\\d{6}$/.test(data.code)) && typeof data.uuid === "string" &&
            /^[0-9a-fA-F-]{36}$/.test(data.uuid)) {
          const ttl = Math.max(30, Math.min(600, Number(data.ttlSeconds) || 300));
          await this.state.storage.put("pair:" + data.code, {
            uuid: data.uuid.toLowerCase(),
            expiresAt: Date.now() + ttl * 1000
          });
          socket.send(JSON.stringify({ type: "pair-registered", code: data.code }));
        }
        return;
      }

      const bytes = this.toBytes(message);
      if (bytes.length < 32 || bytes.length > 4112) return;
      const target = this.bytesToUuid(bytes, 0);
      const outgoing = bytes.slice(16);
      for (const peer of this.state.getWebSockets("client")) {
        const peerInfo = peer.deserializeAttachment() || {};
        if (peerInfo.uuid === target) {
          try { peer.send(outgoing); } catch {}
        }
      }
      return;
    }

    if (attachment.role === "client") {
      if (typeof message === "string") {
        let data;
        try { data = JSON.parse(message); } catch { return; }
        if (data.type === "mic-status" && (data.status === "live" || data.status === "muted") && attachment.uuid) {
          const backend = this.state.getWebSockets("server")[0];
          if (backend) {
            try { backend.send(JSON.stringify({ type: "mic-status", uuid: attachment.uuid, status: data.status })); } catch {}
          }
        }
        return;
      }

      const server = this.state.getWebSockets("server")[0];
      if (!server || !attachment.uuid) return;
      const payload = this.toBytes(message);
      if (payload.length === 0 || payload.length > 4096) return;
      const uuid = this.uuidToBytes(attachment.uuid);
      const frame = new Uint8Array(16 + payload.length);
      frame.set(uuid, 0);
      frame.set(payload, 16);
      try { server.send(frame); } catch {}
    }
  }

  webSocketClose(socket) {
    const attachment = socket.deserializeAttachment() || {};
    if (attachment.role === "client" && attachment.uuid) {
      const backend = this.state.getWebSockets("server")[0];
      if (backend) {
        try { backend.send(JSON.stringify({ type: "client-disconnected", uuid: attachment.uuid })); } catch {}
      }
    }
    if (attachment.role === "server") {
      for (const peer of this.state.getWebSockets("client")) {
        try { peer.close(1011, "Minecraft server disconnected"); } catch {}
      }
    }
    try { socket.close(); } catch {}
  }

  toBytes(message) {
    if (message instanceof ArrayBuffer) return new Uint8Array(message);
    if (ArrayBuffer.isView(message)) return new Uint8Array(message.buffer, message.byteOffset, message.byteLength);
    return new Uint8Array();
  }

  uuidToBytes(value) {
    const hex = value.replace(/-/g, "");
    const out = new Uint8Array(16);
    for (let i = 0; i < 16; i++) out[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
    return out;
  }

  bytesToUuid(bytes, offset) {
    const h = Array.from(bytes.slice(offset, offset + 16), b => b.toString(16).padStart(2, "0")).join("");
    return h.slice(0, 8) + "-" + h.slice(8, 12) + "-" + h.slice(12, 16) + "-" + h.slice(16, 20) + "-" + h.slice(20);
  }
}
