import { Injectable, OnDestroy, signal } from '@angular/core';
import { Client, IMessage, StompSubscription } from '@stomp/stompjs';
import { Observable } from 'rxjs';

// Sự kiện đổi trạng thái vé khám (kênh /topic/queue/clinic, /topic/queue/room/{id})
export interface QueueEvent {
  eventType: string;
  ticketId?: number;
  ticketNumber?: string;
  patientName?: string;
  roomId?: number;
  roomNumber?: string;
  status?: string;
  message?: string;
  timestamp?: string;
}

// Sự kiện xét nghiệm (kênh /topic/lab)
export interface LabEvent {
  eventType: string;
  labOrderId?: number;
  medicalRecordId?: number;
  ticketId?: number;
  roomId?: number;
  status?: string;
  timestamp?: string;
}

export const REALTIME_TOPICS = {
  clinic: '/topic/queue/clinic',
  lab: '/topic/lab',
  room: (roomId: number) => `/topic/queue/room/${roomId}`
};

/**
 * Kết nối WebSocket STOMP dùng chung cho cả ứng dụng (endpoint /ws-queue của backend).
 * - Chỉ mở kết nối khi có màn hình đăng ký nghe, đóng khi không còn ai nghe.
 * - Tự kết nối lại khi mất mạng; trong lúc mất kết nối các màn hình vẫn tự tải lại định kỳ (polling dự phòng).
 */
@Injectable({
  providedIn: 'root'
})
export class RealtimeService implements OnDestroy {
  private readonly brokerUrl = 'ws://localhost:8080/ws-queue';
  private client: Client | null = null;
  private readonly listeners = new Map<string, Set<(body: unknown) => void>>();
  private readonly subscriptions = new Map<string, StompSubscription>();

  /** Đang kết nối WebSocket: màn hình có thể giãn polling dự phòng. */
  readonly connected = signal(false);

  /** Nghe một kênh; huỷ subscribe Observable là ngừng nghe. */
  watch<T = unknown>(topic: string): Observable<T> {
    return new Observable<T>(subscriber => {
      const handler = (body: unknown) => subscriber.next(body as T);
      this.addListener(topic, handler);
      return () => this.removeListener(topic, handler);
    });
  }

  ngOnDestroy(): void {
    this.disconnect();
  }

  private addListener(topic: string, handler: (body: unknown) => void): void {
    let set = this.listeners.get(topic);
    if (!set) {
      set = new Set();
      this.listeners.set(topic, set);
    }
    set.add(handler);
    this.ensureClient();
    if (this.client?.connected && !this.subscriptions.has(topic)) {
      this.subscribeTopic(topic);
    }
  }

  private removeListener(topic: string, handler: (body: unknown) => void): void {
    const set = this.listeners.get(topic);
    if (!set) return;
    set.delete(handler);
    if (set.size === 0) {
      this.listeners.delete(topic);
      this.subscriptions.get(topic)?.unsubscribe();
      this.subscriptions.delete(topic);
    }
    if (this.listeners.size === 0) {
      this.disconnect();
    }
  }

  private ensureClient(): void {
    if (this.client) return;
    if (typeof WebSocket === 'undefined') return; // môi trường không có WebSocket (test): chỉ dùng polling
    this.client = new Client({
      brokerURL: this.brokerUrl,
      reconnectDelay: 5000,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      debug: () => {}
    });
    this.client.onConnect = () => {
      this.connected.set(true);
      this.subscriptions.clear();
      for (const topic of this.listeners.keys()) {
        this.subscribeTopic(topic);
      }
    };
    this.client.onWebSocketClose = () => this.connected.set(false);
    this.client.onStompError = () => this.connected.set(false);
    this.client.activate();
  }

  private subscribeTopic(topic: string): void {
    if (!this.client?.connected) return;
    const sub = this.client.subscribe(topic, (message: IMessage) => {
      let body: unknown = message.body;
      try {
        body = JSON.parse(message.body);
      } catch {
        // Kênh cũ gửi chuỗi thường, giữ nguyên
      }
      this.listeners.get(topic)?.forEach(handler => {
        try {
          handler(body);
        } catch {
          // Lỗi ở một màn hình không làm ảnh hưởng màn hình khác
        }
      });
    });
    this.subscriptions.set(topic, sub);
  }

  private disconnect(): void {
    const client = this.client;
    this.client = null;
    this.subscriptions.clear();
    this.connected.set(false);
    if (client) {
      void client.deactivate();
    }
  }
}
