import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../services/auth.service';

@Component({
  selector: 'app-forgot-password',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink],
  template: `
    <div class="fp-wrapper">
      <div class="fp-container">
        <div class="fp-brand">
          <div class="brand-badge">
            <i class="bi bi-key"></i> Khôi Phục Tài Khoản
          </div>
          <h1 class="fp-title">Quên Mật Khẩu</h1>
          <p class="fp-subtitle">
            Nhập email đã đăng ký. Hệ thống sẽ tạo mật khẩu mới và gửi về hộp thư của bạn.
          </p>
        </div>

        <div class="medical-card fp-card">
          @if (errorMessage()) {
            <div class="alert alert-danger">
              <i class="bi bi-exclamation-triangle-fill"></i>
              <span>{{ errorMessage() }}</span>
            </div>
          }

          @if (successMessage()) {
            <div class="alert alert-success">
              <i class="bi bi-check-circle-fill"></i>
              <span>{{ successMessage() }}</span>
            </div>
            <p class="hint">
              Không thấy email? Hãy kiểm tra thư mục Spam/Quảng cáo. Sau khi đăng nhập, bạn nên đổi mật khẩu tại trang Hồ sơ cá nhân.
            </p>
            <a routerLink="/login" class="btn btn-primary btn-submit">
              <i class="bi bi-box-arrow-in-right"></i> Về trang Đăng nhập
            </a>
          } @else {
            <form (ngSubmit)="onSubmit()" class="fp-form">
              <div class="form-group">
                <label class="form-label required" for="email">Email</label>
                <div class="input-wrapper">
                  <i class="bi bi-envelope input-icon"></i>
                  <input
                    id="email"
                    type="email"
                    class="form-control"
                    [(ngModel)]="email"
                    name="email"
                    placeholder="Nhập email đã đăng ký..."
                    required
                  />
                </div>
              </div>

              <button
                type="submit"
                class="btn btn-primary btn-submit"
                [disabled]="isLoading() || !email.trim()"
              >
                @if (isLoading()) {
                  <span class="spinner-sm"></span> Đang xử lý...
                } @else {
                  <i class="bi bi-send"></i> Gửi mật khẩu mới
                }
              </button>
            </form>
          }

          <div class="back-prompt">
            Đã nhớ mật khẩu?
            <a routerLink="/login" class="back-link">Quay lại đăng nhập</a>
          </div>
        </div>
      </div>
    </div>
  `,
  styles: [`
    .fp-wrapper {
      min-height: calc(100vh - 120px);
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 2.5rem 1rem;
      background-color: var(--bg-main);
    }

    .fp-container {
      width: 100%;
      max-width: 460px;
      display: flex;
      flex-direction: column;
      gap: 1.25rem;
    }

    .fp-brand { text-align: center; }

    .brand-badge {
      display: inline-flex;
      align-items: center;
      gap: 0.35rem;
      background-color: var(--primary-50);
      color: var(--primary-700);
      font-size: 0.775rem;
      font-weight: 700;
      padding: 0.3rem 0.8rem;
      border-radius: var(--radius-full);
      margin-bottom: 0.6rem;
      border: 1px solid var(--primary-200);
      text-transform: uppercase;
      letter-spacing: 0.04em;
    }

    .fp-title {
      font-size: 1.85rem;
      font-weight: 800;
      color: var(--primary-950);
      letter-spacing: -0.01em;
      margin-bottom: 0.35rem;
    }

    .fp-subtitle {
      font-size: 0.885rem;
      color: var(--text-muted);
      line-height: 1.45;
      max-width: 380px;
      margin: 0 auto;
    }

    .fp-card {
      padding: 2rem 2.25rem;
      background-color: #ffffff;
      border: 1px solid var(--border-color);
      border-radius: var(--radius-md);
      box-shadow: var(--shadow-sm);
    }

    .input-wrapper {
      position: relative;
      display: flex;
      align-items: center;
    }

    .input-icon {
      position: absolute;
      left: 0.85rem;
      color: var(--text-light);
      font-size: 1.05rem;
      pointer-events: none;
    }

    .form-control { padding-left: 2.5rem; }

    .btn-submit {
      width: 100%;
      padding: 0.75rem;
      font-size: 0.95rem;
      margin-top: 0.35rem;
      justify-content: center;
      text-decoration: none;
    }

    .hint {
      font-size: 0.82rem;
      color: var(--text-muted);
      margin: 0.75rem 0 1rem;
      line-height: 1.45;
    }

    .back-prompt {
      text-align: center;
      font-size: 0.85rem;
      color: var(--text-muted);
      margin-top: 1.25rem;
      padding-top: 1rem;
      border-top: 1px solid var(--border-color);
    }

    .back-link {
      color: var(--primary-600);
      font-weight: 700;
      margin-left: 0.25rem;
    }

    .back-link:hover { text-decoration: underline; }
  `]
})
export class ForgotPasswordComponent {
  private readonly authService = inject(AuthService);

  email = '';

  readonly isLoading = signal(false);
  readonly errorMessage = signal<string | null>(null);
  readonly successMessage = signal<string | null>(null);

  onSubmit(): void {
    const email = this.email.trim();
    if (!email) return;

    this.isLoading.set(true);
    this.errorMessage.set(null);

    this.authService.forgotPassword(email).subscribe({
      next: res => {
        this.isLoading.set(false);
        if (res.success) {
          this.successMessage.set(res.message || 'Mật khẩu mới đã được gửi tới email của bạn');
        } else {
          this.errorMessage.set(res.message || 'Không thể xử lý yêu cầu, vui lòng thử lại');
        }
      },
      error: err => {
        this.isLoading.set(false);
        this.errorMessage.set(err.error?.message || 'Không thể xử lý yêu cầu, vui lòng thử lại');
      }
    });
  }
}
