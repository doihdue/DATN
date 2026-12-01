import { Injectable, signal } from '@angular/core';

export type PopupType = 'info' | 'success' | 'warning' | 'error';

export interface PopupState {
  title: string;
  message: string;
  type: PopupType;
}

@Injectable({
  providedIn: 'root'
})
export class NotificationService {
  readonly popup = signal<PopupState | null>(null);

  show(message: string, type: PopupType = 'info', title?: string): void {
    const defaultTitle =
      type === 'success' ? 'Thành công' :
      type === 'error' ? 'Thông báo lỗi' :
      type === 'warning' ? 'Lưu ý' :
      'Thông báo';

    this.popup.set({
      title: title || defaultTitle,
      message,
      type
    });
  }

  success(message: string, title = 'Thành công'): void {
    this.show(message, 'success', title);
  }

  warning(message: string, title = 'Lưu ý'): void {
    this.show(message, 'warning', title);
  }

  error(message: string, title = 'Thông báo'): void {
    this.show(message, 'error', title);
  }

  close(): void {
    this.popup.set(null);
  }
}
