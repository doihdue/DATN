import { Component, HostListener, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { NotificationService } from '../../services/notification.service';

@Component({
  selector: 'app-global-popup',
  standalone: true,
  imports: [CommonModule],
  template: `
    @if (notification.popup(); as p) {
      <div class="gp-backdrop" (click)="notification.close()" role="dialog" aria-modal="true">
        <div class="gp-card" (click)="$event.stopPropagation()">
          <div class="gp-header">
            <div class="gp-icon" [ngClass]="'gp-icon-' + p.type">
              @switch (p.type) {
                @case ('success') { <i class="bi bi-check-circle-fill"></i> }
                @case ('warning') { <i class="bi bi-exclamation-triangle-fill"></i> }
                @case ('error') { <i class="bi bi-exclamation-circle-fill"></i> }
                @default { <i class="bi bi-info-circle-fill"></i> }
              }
            </div>
            <h3 class="gp-title">{{ p.title }}</h3>
            <button type="button" class="gp-close-x" (click)="notification.close()" aria-label="Đóng">
              <i class="bi bi-x-lg"></i>
            </button>
          </div>
          <div class="gp-body">
            <p class="gp-message">{{ p.message }}</p>
          </div>
          <div class="gp-footer">
            <button type="button" class="gp-btn" [ngClass]="'gp-btn-' + p.type" (click)="notification.close()">
              Đã hiểu
            </button>
          </div>
        </div>
      </div>
    }
  `,
  styles: [`
    .gp-backdrop {
      position: fixed;
      inset: 0;
      z-index: 9999;
      background: rgba(15, 23, 42, 0.5);
      backdrop-filter: blur(2px);
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 16px;
      animation: gpFadeIn 0.15s ease-out;
    }

    .gp-card {
      width: 100%;
      max-width: 440px;
      background: #ffffff;
      border-radius: 14px;
      box-shadow: 0 20px 50px rgba(15, 23, 42, 0.25);
      border: 1px solid #e2e8f0;
      overflow: hidden;
      animation: gpPopIn 0.18s ease-out;
    }

    .gp-header {
      display: flex;
      align-items: center;
      gap: 12px;
      padding: 16px 20px 12px;
      border-bottom: 1px solid #f1f5f9;
    }

    .gp-icon {
      width: 36px;
      height: 36px;
      border-radius: 10px;
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: 18px;
      flex-shrink: 0;
    }

    .gp-icon-success { background: #dcfce7; color: #16a34a; }
    .gp-icon-warning { background: #fef3c7; color: #d97706; }
    .gp-icon-error { background: #fee2e2; color: #dc2626; }
    .gp-icon-info { background: #dbeafe; color: #2563eb; }

    .gp-title {
      flex: 1;
      margin: 0;
      font-size: 16px;
      font-weight: 600;
      color: #0f172a;
    }

    .gp-close-x {
      background: transparent;
      border: none;
      color: #64748b;
      cursor: pointer;
      padding: 4px;
      border-radius: 6px;
      display: flex;
      align-items: center;
      justify-content: center;

      &:hover {
        background: #f1f5f9;
        color: #0f172a;
      }
    }

    .gp-body {
      padding: 16px 20px;
    }

    .gp-message {
      margin: 0;
      font-size: 14.5px;
      line-height: 1.55;
      color: #334155;
      white-space: pre-line;
    }

    .gp-footer {
      padding: 12px 20px 16px;
      display: flex;
      justify-content: flex-end;
    }

    .gp-btn {
      padding: 8px 20px;
      border: none;
      border-radius: 8px;
      font-size: 14px;
      font-weight: 600;
      cursor: pointer;
      color: #ffffff;
      transition: filter 0.15s ease;

      &:hover { filter: brightness(0.92); }
    }

    .gp-btn-success { background: #16a34a; }
    .gp-btn-warning { background: #d97706; }
    .gp-btn-error { background: #dc2626; }
    .gp-btn-info { background: #2563eb; }

    @keyframes gpFadeIn {
      from { opacity: 0; }
      to { opacity: 1; }
    }

    @keyframes gpPopIn {
      from { opacity: 0; transform: scale(0.95); }
      to { opacity: 1; transform: scale(1); }
    }
  `]
})
export class GlobalPopupComponent {
  readonly notification = inject(NotificationService);

  @HostListener('document:keydown.escape')
  onEscape(): void {
    if (this.notification.popup()) {
      this.notification.close();
    }
  }
}
