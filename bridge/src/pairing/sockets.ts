import type { WebSocket } from 'ws';

/** `paired`: the TV's device token, for connecting from now on (docs/bridge-api.md). */
export function pairedMessage(deviceToken: string): string {
  return JSON.stringify({ t: 'paired', v: 1, deviceToken });
}

/** `error`, such as `pairing_failed` or `pairing_expired` (docs/bridge-api.md). */
export function errorMessage(code: string, message: string): string {
  return JSON.stringify({ t: 'error', v: 1, code, message });
}

/** `pair.requests`: every pairing waiting for a yes, whole, to the devices that can give it (docs/bridge-api.md). */
export function pairRequestsMessage(requests: readonly { id: string; code: string; expiresAt: string }[]): string {
  return JSON.stringify({ t: 'pair.requests', v: 1, requests });
}

/** The sockets of paired devices that said they can show "Let this device pair?". */
export class Approvers {
  private readonly sockets = new Set<WebSocket>();

  add(socket: WebSocket): boolean {
    if (this.sockets.has(socket)) return false;
    this.sockets.add(socket);
    socket.once('close', () => this.sockets.delete(socket));
    return true;
  }

  send(message: string): void {
    for (const socket of this.sockets) socket.send(message);
  }
}

/** The WebSockets of TVs waiting on each pairing, to tell them how it went. */
export class PairingSockets {
  private readonly byPairing = new Map<string, Set<WebSocket>>();

  add(pairingId: string, socket: WebSocket): void {
    let sockets = this.byPairing.get(pairingId);
    if (!sockets) {
      sockets = new Set();
      this.byPairing.set(pairingId, sockets);
    }
    const set = sockets;
    set.add(socket);
    socket.once('close', () => {
      set.delete(socket);
      if (set.size === 0 && this.byPairing.get(pairingId) === set) this.byPairing.delete(pairingId);
    });
  }

  send(pairingId: string, message: string): void {
    for (const socket of this.byPairing.get(pairingId) ?? []) socket.send(message);
  }

  /** Closes a pairing's sockets, after a last message if there is one. */
  finish(pairingId: string, message?: string, reason = ''): void {
    for (const socket of this.byPairing.get(pairingId) ?? []) {
      if (message) socket.send(message);
      socket.close(1000, reason);
    }
  }
}
