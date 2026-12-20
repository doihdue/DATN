import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RoomService } from '../../services/room.service';
import { ExaminationRoom, ExaminationRoomRequest, RoomType } from '../../models/schedule.model';

interface RoomTypeOption {
  value: RoomType;
  label: string;
  hint: string;
}

// Quản lý phòng: phòng khám của bác sĩ và phòng cận lâm sàng (xét nghiệm, CĐHA) của kỹ thuật viên
@Component({
  selector: 'app-rooms',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <div class="rooms-page">
      <div class="page-header">
        <div>
          <div class="header-badge"><i class="bi bi-door-open-fill"></i> Cơ sở vật chất</div>
          <h1 class="page-title">Quản lý phòng</h1>
          <p class="page-subtitle">
            Phòng khám của bác sĩ và phòng xét nghiệm, chẩn đoán hình ảnh của kỹ thuật viên
          </p>
        </div>
        <button class="btn btn-primary" (click)="openAddModal()">
          <i class="bi bi-plus-lg"></i> Thêm phòng
        </button>
      </div>

      <div class="filter-card">
        <div class="search-box">
          <i class="bi bi-search"></i>
          <input type="text" class="search-input" placeholder="Tìm theo số phòng, tên phòng"
                 [ngModel]="keyword()" (ngModelChange)="onKeywordChange($event)" />
        </div>
        <div class="type-tabs">
          <button type="button" class="type-tab" [class.active]="typeFilter() === 'ALL'" (click)="setTypeFilter('ALL')">
            Tất cả <span class="count">{{ rooms().length }}</span>
          </button>
          @for (t of roomTypes; track t.value) {
            <button type="button" class="type-tab" [class.active]="typeFilter() === t.value" (click)="setTypeFilter(t.value)">
              {{ t.label }} <span class="count">{{ countByType(t.value) }}</span>
            </button>
          }
        </div>
      </div>

      @if (alertMessage()) {
        <div class="alert-floating" [class.alert-success]="alertType() === 'success'" [class.alert-danger]="alertType() === 'error'">
          <span>{{ alertMessage() }}</span>
          <button type="button" class="alert-close" (click)="alertMessage.set(null)" aria-label="Đóng">×</button>
        </div>
      }

      <div class="table-card">
        @if (loading()) {
          <div class="state-box">Đang tải danh sách phòng...</div>
        } @else if (filteredRooms().length === 0) {
          <div class="state-box">Không có phòng phù hợp.</div>
        } @else {
          <div class="table-responsive">
            <table class="room-table">
              <thead>
                <tr>
                  <th style="width: 110px;">Số phòng</th>
                  <th>Tên phòng</th>
                  <th style="width: 80px; text-align: center;">Tầng</th>
                  <th style="width: 220px;">Loại phòng</th>
                  <th style="width: 220px;">Người làm việc</th>
                  <th style="width: 150px;">Tình trạng</th>
                  <th style="width: 110px; text-align: center;">Thao tác</th>
                </tr>
              </thead>
              <tbody>
                @for (room of paginatedRooms(); track room.id) {
                  <tr>
                    <td><strong>{{ room.roomNumber }}</strong></td>
                    <td>{{ room.roomName || '—' }}</td>
                    <td style="text-align: center;">{{ room.floor ?? '—' }}</td>
                    <td><span class="type-badge" [ngClass]="'type-' + room.roomType">{{ typeLabel(room.roomType) }}</span></td>
                    <td class="text-muted">{{ typeHint(room.roomType) }}</td>
                    <td>
                      @if (room.inUse) {
                        <span class="usage used">Đang sử dụng</span>
                      } @else {
                        <span class="usage">Chưa sử dụng</span>
                      }
                    </td>
                    <td>
                      <div class="row-actions">
                        <button class="btn-action" (click)="openEditModal(room)" title="Sửa phòng" aria-label="Sửa">
                          <i class="bi bi-pencil-fill"></i>
                        </button>
                        <button class="btn-action btn-action-delete" (click)="askDelete(room)"
                                [disabled]="room.inUse"
                                [title]="room.inUse ? 'Phòng đã có lịch trực hoặc vé khám, không xoá được' : 'Xoá phòng'"
                                aria-label="Xoá">
                          <i class="bi bi-trash3-fill"></i>
                        </button>
                      </div>
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>

          <!-- Phân trang -->
          <div class="pagination-footer">
            <div class="pagination-info">
              <span>
                Hiển thị <strong>{{ startIndex() }} - {{ endIndex() }}</strong> trên tổng số <strong>{{ filteredRooms().length }}</strong> phòng
              </span>
              <div class="page-size-selector">
                <label for="roomPageSize">Số dòng/trang:</label>
                <select id="roomPageSize" class="form-select-sm" [ngModel]="pageSize()" (ngModelChange)="onPageSizeChange($event)">
                  @for (opt of pageSizeOptions; track opt) {
                    <option [ngValue]="opt">{{ opt }}</option>
                  }
                </select>
              </div>
            </div>

            <div class="pagination-controls">
              <button class="btn-page btn-page-nav" [disabled]="currentPage() === 1" (click)="goToPage(1)" title="Về trang đầu tiên">
                <i class="bi bi-chevron-double-left"></i>
              </button>
              <button class="btn-page btn-page-nav" [disabled]="currentPage() === 1" (click)="goToPage(currentPage() - 1)" title="Trang trước">
                <i class="bi bi-chevron-left"></i> Trước
              </button>
              <div class="page-numbers-group">
                @for (p of pagesList(); track p) {
                  <button class="btn-page" [class.active]="currentPage() === p" (click)="goToPage(p)">{{ p }}</button>
                }
              </div>
              <button class="btn-page btn-page-nav" [disabled]="currentPage() === totalPages()" (click)="goToPage(currentPage() + 1)" title="Trang sau">
                Sau <i class="bi bi-chevron-right"></i>
              </button>
              <button class="btn-page btn-page-nav" [disabled]="currentPage() === totalPages()" (click)="goToPage(totalPages())" title="Đến trang cuối cùng">
                <i class="bi bi-chevron-double-right"></i>
              </button>
            </div>
          </div>
        }
      </div>

      <!-- Thêm / sửa phòng -->
      @if (showModal()) {
        <div class="modal-backdrop" (click)="closeModal()">
          <div class="modal-box" (click)="$event.stopPropagation()">
            <div class="modal-head">
              <h2>{{ editingRoom() ? 'Sửa phòng ' + editingRoom()!.roomNumber : 'Thêm phòng' }}</h2>
              <button type="button" class="modal-close" (click)="closeModal()" aria-label="Đóng">×</button>
            </div>
            <div class="modal-content">
              @if (formError()) {
                <div class="form-error">{{ formError() }}</div>
              }
              <div class="form-grid">
                <div class="form-group">
                  <label class="form-label required">Số phòng</label>
                  <input type="text" class="form-control" [(ngModel)]="form.roomNumber" placeholder="VD: P.206" maxlength="50" />
                </div>
                <div class="form-group">
                  <label class="form-label">Tầng</label>
                  <input type="number" class="form-control" [(ngModel)]="form.floor" min="0" max="100" />
                </div>
                <div class="form-group form-full">
                  <label class="form-label">Tên phòng</label>
                  <input type="text" class="form-control" [(ngModel)]="form.roomName" placeholder="VD: Phòng Siêu Âm 2" maxlength="150" />
                </div>
                <div class="form-group form-full">
                  <label class="form-label required">Loại phòng</label>
                  <div class="type-options">
                    @for (t of roomTypes; track t.value) {
                      <label class="type-option" [class.selected]="form.roomType === t.value" [class.disabled]="typeLocked()">
                        <input type="radio" name="roomType" [value]="t.value" [(ngModel)]="form.roomType" [disabled]="typeLocked()" />
                        <span>
                          <strong>{{ t.label }}</strong>
                          <small>{{ t.hint }}</small>
                        </span>
                      </label>
                    }
                  </div>
                  @if (typeLocked()) {
                    <small class="form-hint">Phòng đã có lịch trực hoặc vé khám nên không đổi được loại phòng.</small>
                  }
                </div>
              </div>
            </div>
            <div class="modal-foot">
              <button class="btn btn-outline" (click)="closeModal()">Hủy</button>
              <button class="btn btn-primary" [disabled]="saving()" (click)="save()">
                {{ saving() ? 'Đang lưu...' : (editingRoom() ? 'Lưu thay đổi' : 'Thêm phòng') }}
              </button>
            </div>
          </div>
        </div>
      }

      <!-- Xác nhận xoá -->
      @if (deletingRoom(); as room) {
        <div class="modal-backdrop" (click)="deletingRoom.set(null)">
          <div class="modal-box modal-sm" (click)="$event.stopPropagation()">
            <div class="modal-head">
              <h2>Xoá phòng {{ room.roomNumber }}?</h2>
              <button type="button" class="modal-close" (click)="deletingRoom.set(null)" aria-label="Đóng">×</button>
            </div>
            <div class="modal-content">
              <p>Phòng <strong>{{ room.roomNumber }}</strong>{{ room.roomName ? ' – ' + room.roomName : '' }} sẽ bị xoá khỏi hệ thống.</p>
            </div>
            <div class="modal-foot">
              <button class="btn btn-outline" (click)="deletingRoom.set(null)">Hủy</button>
              <button class="btn btn-danger" [disabled]="saving()" (click)="confirmDelete(room)">Xoá phòng</button>
            </div>
          </div>
        </div>
      }
    </div>
  `,
  styles: [`
    .rooms-page {
      padding: 1.5rem 0 3rem;
      max-width: 1300px;
      margin: 0 auto;
    }

    .page-header {
      display: flex;
      justify-content: space-between;
      align-items: flex-start;
      gap: 1rem;
      flex-wrap: wrap;
      margin-bottom: 1.5rem;
    }

    .header-badge {
      display: inline-flex;
      align-items: center;
      gap: 0.4rem;
      padding: 0.25rem 0.75rem;
      background: var(--primary-100);
      color: var(--primary-800);
      font-size: 0.8rem;
      font-weight: 700;
      border-radius: var(--radius-full);
      margin-bottom: 0.5rem;
    }

    .page-title {
      font-size: 2rem;
      font-weight: 800;
      margin: 0 0 0.4rem;
      color: var(--text-main);
    }

    .page-subtitle {
      color: var(--text-muted);
      margin: 0;
    }

    .filter-card {
      background: #ffffff;
      border: 1px solid var(--border-color);
      border-radius: var(--radius-lg);
      padding: 1rem 1.25rem;
      display: flex;
      align-items: center;
      gap: 1rem;
      flex-wrap: wrap;
      margin-bottom: 1.25rem;
    }

    .search-box {
      display: flex;
      align-items: center;
      gap: 0.6rem;
      flex: 1;
      min-width: 240px;
      background: #f8fafc;
      border: 1px solid var(--border-color);
      border-radius: var(--radius-md);
      padding: 0.5rem 0.9rem;
    }

    .search-box i { color: var(--text-muted); }

    .search-input {
      border: none;
      background: transparent;
      outline: none;
      width: 100%;
      font-size: 0.95rem;
    }

    .type-tabs {
      display: flex;
      gap: 0.5rem;
      flex-wrap: wrap;
    }

    .type-tab {
      border: 1px solid var(--border-color);
      background: #ffffff;
      border-radius: var(--radius-full);
      padding: 0.4rem 0.9rem;
      font-size: 0.88rem;
      font-weight: 600;
      color: var(--text-secondary);
      cursor: pointer;
    }

    .type-tab.active {
      background: var(--primary-600);
      border-color: var(--primary-600);
      color: #ffffff;
    }

    .type-tab .count {
      margin-left: 0.3rem;
      opacity: 0.75;
    }

    .table-card {
      background: #ffffff;
      border: 1px solid var(--border-color);
      border-radius: var(--radius-lg);
      overflow: hidden;
    }

    .table-responsive { overflow-x: auto; }

    .room-table {
      width: 100%;
      border-collapse: collapse;
      font-size: 0.92rem;
    }

    .room-table th {
      background: #f8fafc;
      color: #475569;
      font-weight: 700;
      font-size: 0.8rem;
      text-align: left;
      padding: 0.85rem 1rem;
      border-bottom: 2px solid var(--border-color);
      white-space: nowrap;
    }

    .room-table td {
      padding: 0.8rem 1rem;
      border-bottom: 1px solid #f1f5f9;
      vertical-align: middle;
    }

    .room-table tbody tr:hover { background: #f8fafc; }

    .text-muted {
      color: var(--text-muted);
      font-size: 0.86rem;
    }

    .type-badge {
      display: inline-block;
      padding: 0.25rem 0.7rem;
      border-radius: var(--radius-full);
      font-size: 0.8rem;
      font-weight: 700;
      white-space: nowrap;
    }

    .type-KHAM { background: var(--primary-50); color: var(--primary-800); border: 1px solid var(--primary-200); }
    .type-XET_NGHIEM { background: #ecfdf5; color: #047857; border: 1px solid #a7f3d0; }
    .type-CHAN_DOAN_HINH_ANH { background: #fffbeb; color: #b45309; border: 1px solid #fde68a; }

    .usage {
      font-size: 0.82rem;
      color: var(--text-muted);
    }

    .usage.used {
      color: var(--text-main);
      font-weight: 600;
    }

    .row-actions {
      display: flex;
      justify-content: center;
      gap: 0.4rem;
    }

    .btn-action {
      width: 34px;
      height: 34px;
      border-radius: var(--radius-sm);
      border: 1px solid var(--border-color);
      background: #ffffff;
      color: var(--primary-700);
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      justify-content: center;
    }

    .btn-action:hover:not(:disabled) { background: var(--primary-50); }
    .btn-action-delete { color: #dc2626; }
    .btn-action-delete:hover:not(:disabled) { background: #fef2f2; }
    .btn-action:disabled { opacity: 0.35; cursor: not-allowed; }

    /* Phân trang (cùng kiểu các màn quản lý khác) */
    .pagination-footer {
      padding: 1rem 1.35rem;
      border-top: 1.5px solid #f1f5f9;
      display: flex;
      justify-content: space-between;
      align-items: center;
      flex-wrap: wrap;
      gap: 1rem;
    }

    .pagination-info {
      display: flex;
      align-items: center;
      gap: 1.5rem;
      font-size: 0.88rem;
      color: #475569;
      flex-wrap: wrap;
    }

    .pagination-info strong { color: #0f172a; }

    .page-size-selector {
      display: flex;
      align-items: center;
      gap: 0.5rem;
      font-size: 0.85rem;
    }

    .form-select-sm {
      padding: 0.35rem 0.65rem;
      border: 1.5px solid #cbd5e1;
      border-radius: 6px;
      color: #0f172a;
      font-weight: 700;
      background: #ffffff;
    }

    .pagination-controls {
      display: flex;
      align-items: center;
      gap: 0.35rem;
    }

    .btn-page {
      min-width: 34px;
      height: 34px;
      padding: 0 0.5rem;
      border-radius: 8px;
      border: 1px solid #cbd5e1;
      background: #ffffff;
      color: #334155;
      font-weight: 700;
      font-size: 0.85rem;
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      justify-content: center;
    }

    .btn-page:hover:not(:disabled) {
      background: var(--primary-50);
      border-color: var(--primary-600);
      color: var(--primary-600);
    }

    .btn-page.active {
      background: var(--primary-600);
      border-color: var(--primary-600);
      color: #ffffff;
    }

    .btn-page:disabled {
      opacity: 0.45;
      cursor: not-allowed;
      background: #f8fafc;
      border-color: #e2e8f0;
    }

    .btn-page-nav {
      gap: 0.25rem;
      padding: 0 0.75rem;
    }

    .page-numbers-group {
      display: flex;
      gap: 0.3rem;
    }

    .state-box {
      padding: 3rem 1rem;
      text-align: center;
      color: var(--text-muted);
    }

    .alert-floating {
      position: fixed;
      top: 1.25rem;
      right: 1.25rem;
      z-index: 3000;
      display: flex;
      align-items: center;
      gap: 0.75rem;
      padding: 0.8rem 1rem;
      border-radius: var(--radius-md);
      border: 1px solid transparent;
      box-shadow: 0 10px 25px rgba(15, 23, 42, 0.12);
      max-width: 420px;
      font-size: 0.92rem;
    }

    .alert-success { background: #ecfdf5; border-color: #a7f3d0; color: #065f46; }
    .alert-danger { background: #fef2f2; border-color: #fecaca; color: #991b1b; }

    .alert-close {
      background: none;
      border: none;
      font-size: 1.2rem;
      cursor: pointer;
      color: inherit;
    }

    /* Modal */
    .modal-backdrop {
      position: fixed;
      inset: 0;
      background: rgba(15, 23, 42, 0.45);
      z-index: 2000;
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 1rem;
    }

    .modal-box {
      background: #ffffff;
      border-radius: var(--radius-lg);
      width: 100%;
      max-width: 620px;
      box-shadow: 0 20px 50px rgba(15, 23, 42, 0.2);
    }

    .modal-sm { max-width: 440px; }

    .modal-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 1rem 1.25rem;
      border-bottom: 1px solid var(--border-color);
    }

    .modal-head h2 {
      font-size: 1.15rem;
      margin: 0;
    }

    .modal-close {
      background: none;
      border: none;
      font-size: 1.5rem;
      line-height: 1;
      cursor: pointer;
      color: var(--text-muted);
    }

    .modal-content { padding: 1.25rem; }

    .modal-foot {
      display: flex;
      justify-content: flex-end;
      gap: 0.6rem;
      padding: 0.9rem 1.25rem;
      border-top: 1px solid var(--border-color);
    }

    .form-grid {
      display: grid;
      grid-template-columns: 2fr 1fr;
      gap: 0 1rem;
    }

    .form-full { grid-column: 1 / -1; }

    .form-error {
      background: #fef2f2;
      border: 1px solid #fecaca;
      color: #991b1b;
      border-radius: var(--radius-md);
      padding: 0.6rem 0.85rem;
      margin-bottom: 1rem;
      font-size: 0.9rem;
    }

    .type-options {
      display: grid;
      gap: 0.5rem;
    }

    .type-option {
      display: flex;
      align-items: flex-start;
      gap: 0.6rem;
      padding: 0.65rem 0.85rem;
      border: 1px solid var(--border-color);
      border-radius: var(--radius-md);
      cursor: pointer;
    }

    .type-option input { margin-top: 0.25rem; }

    .type-option span {
      display: flex;
      flex-direction: column;
    }

    .type-option small { color: var(--text-muted); }

    .type-option.selected {
      border-color: var(--primary-500);
      background: var(--primary-50);
    }

    .type-option.disabled {
      cursor: not-allowed;
      opacity: 0.7;
    }

    @media (max-width: 640px) {
      .form-grid { grid-template-columns: 1fr; }
    }
  `]
})
export class RoomsComponent implements OnInit {
  private readonly roomService = inject(RoomService);

  readonly roomTypes: RoomTypeOption[] = [
    { value: 'KHAM', label: 'Phòng khám', hint: 'Bác sĩ, theo lịch trực' },
    { value: 'XET_NGHIEM', label: 'Phòng xét nghiệm', hint: 'KTV khoa Xét nghiệm' },
    { value: 'CHAN_DOAN_HINH_ANH', label: 'Phòng chẩn đoán hình ảnh', hint: 'KTV khoa Chẩn đoán hình ảnh' },
  ];

  readonly rooms = signal<ExaminationRoom[]>([]);
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly keyword = signal('');
  readonly typeFilter = signal<RoomType | 'ALL'>('ALL');

  readonly showModal = signal(false);
  readonly editingRoom = signal<ExaminationRoom | null>(null);
  readonly deletingRoom = signal<ExaminationRoom | null>(null);
  readonly formError = signal<string | null>(null);
  readonly alertMessage = signal<string | null>(null);
  readonly alertType = signal<'success' | 'error'>('success');
  private alertTimer: ReturnType<typeof setTimeout> | null = null;

  form: ExaminationRoomRequest = this.emptyForm();

  readonly filteredRooms = computed(() => {
    const q = this.keyword().trim().toLowerCase();
    const type = this.typeFilter();
    return this.rooms().filter(r =>
      (type === 'ALL' || r.roomType === type) &&
      (!q || r.roomNumber.toLowerCase().includes(q) || (r.roomName || '').toLowerCase().includes(q)));
  });

  // Phân trang
  readonly currentPage = signal(1);
  readonly pageSize = signal(10);
  readonly pageSizeOptions = [5, 10, 15, 20];

  readonly totalPages = computed(() => Math.max(1, Math.ceil(this.filteredRooms().length / this.pageSize())));

  readonly paginatedRooms = computed(() => {
    const start = (this.currentPage() - 1) * this.pageSize();
    return this.filteredRooms().slice(start, start + this.pageSize());
  });

  readonly startIndex = computed(() =>
    this.filteredRooms().length === 0 ? 0 : (this.currentPage() - 1) * this.pageSize() + 1);

  readonly endIndex = computed(() => Math.min(this.currentPage() * this.pageSize(), this.filteredRooms().length));

  // Tối đa 5 nút số trang quanh trang hiện tại
  readonly pagesList = computed(() => {
    const total = this.totalPages();
    const maxVisible = 5;
    let start = Math.max(1, this.currentPage() - Math.floor(maxVisible / 2));
    const end = Math.min(total, start + maxVisible - 1);
    start = Math.max(1, Math.min(start, end - maxVisible + 1));
    const pages: number[] = [];
    for (let i = start; i <= end; i++) pages.push(i);
    return pages;
  });

  // Phòng đang được dùng thì khoá ô loại phòng (backend cũng chặn)
  readonly typeLocked = computed(() => !!this.editingRoom()?.inUse);

  ngOnInit(): void {
    this.loadRooms();
  }

  loadRooms(): void {
    this.loading.set(true);
    this.roomService.getRooms().subscribe({
      next: res => {
        this.rooms.set(res.data || []);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.showAlert(err.error?.message || 'Không tải được danh sách phòng', 'error');
      }
    });
  }

  onKeywordChange(value: string): void {
    this.keyword.set(value);
    this.currentPage.set(1);
  }

  setTypeFilter(type: RoomType | 'ALL'): void {
    this.typeFilter.set(type);
    this.currentPage.set(1);
  }

  goToPage(page: number): void {
    if (page >= 1 && page <= this.totalPages()) {
      this.currentPage.set(page);
    }
  }

  onPageSizeChange(size: number): void {
    this.pageSize.set(Number(size));
    this.currentPage.set(1);
  }

  // Sau khi xoá, trang hiện tại có thể không còn dòng nào
  private clampPage(): void {
    if (this.currentPage() > this.totalPages()) {
      this.currentPage.set(this.totalPages());
    }
  }

  countByType(type: RoomType): number {
    return this.rooms().filter(r => r.roomType === type).length;
  }

  typeLabel(type?: RoomType): string {
    return this.roomTypes.find(t => t.value === (type || 'KHAM'))?.label || 'Phòng khám';
  }

  typeHint(type?: RoomType): string {
    return this.roomTypes.find(t => t.value === (type || 'KHAM'))?.hint || '';
  }

  openAddModal(): void {
    this.editingRoom.set(null);
    this.form = this.emptyForm();
    this.formError.set(null);
    this.showModal.set(true);
  }

  openEditModal(room: ExaminationRoom): void {
    this.editingRoom.set(room);
    this.form = {
      roomNumber: room.roomNumber,
      roomName: room.roomName || '',
      floor: room.floor ?? null,
      roomType: room.roomType || 'KHAM'
    };
    this.formError.set(null);
    this.showModal.set(true);
  }

  closeModal(): void {
    this.showModal.set(false);
  }

  save(): void {
    if (!this.form.roomNumber?.trim()) {
      this.formError.set('Vui lòng nhập số phòng');
      return;
    }
    const payload: ExaminationRoomRequest = {
      roomNumber: this.form.roomNumber.trim(),
      roomName: this.form.roomName?.trim() || undefined,
      floor: this.form.floor === null || this.form.floor === undefined || (this.form.floor as unknown) === ''
        ? null : Number(this.form.floor),
      roomType: this.form.roomType
    };
    const editing = this.editingRoom();
    const request$ = editing
      ? this.roomService.updateRoom(editing.id, payload)
      : this.roomService.createRoom(payload);

    this.saving.set(true);
    request$.subscribe({
      next: res => {
        this.saving.set(false);
        this.showModal.set(false);
        const saved = res.data;
        if (saved) {
          this.rooms.update(list => {
            const next = editing ? list.map(r => r.id === saved.id ? saved : r) : [...list, saved];
            return next.sort((a, b) => a.roomNumber.localeCompare(b.roomNumber));
          });
        }
        this.showAlert(editing ? 'Đã cập nhật phòng ' + payload.roomNumber : 'Đã thêm phòng ' + payload.roomNumber.toUpperCase(), 'success');
      },
      error: err => {
        this.saving.set(false);
        const fieldErrors = err.error?.data && typeof err.error.data === 'object'
          ? Object.values(err.error.data).join('. ') : '';
        this.formError.set(fieldErrors || err.error?.message || 'Không lưu được phòng');
      }
    });
  }

  askDelete(room: ExaminationRoom): void {
    if (room.inUse) return;
    this.deletingRoom.set(room);
  }

  confirmDelete(room: ExaminationRoom): void {
    this.saving.set(true);
    this.roomService.deleteRoom(room.id).subscribe({
      next: () => {
        this.saving.set(false);
        this.deletingRoom.set(null);
        this.rooms.update(list => list.filter(r => r.id !== room.id));
        this.clampPage();
        this.showAlert('Đã xoá phòng ' + room.roomNumber, 'success');
      },
      error: err => {
        this.saving.set(false);
        this.deletingRoom.set(null);
        this.showAlert(err.error?.message || 'Không xoá được phòng', 'error');
      }
    });
  }

  private emptyForm(): ExaminationRoomRequest {
    return { roomNumber: '', roomName: '', floor: null, roomType: 'KHAM' };
  }

  private showAlert(message: string, type: 'success' | 'error'): void {
    if (this.alertTimer) clearTimeout(this.alertTimer);
    this.alertMessage.set(message);
    this.alertType.set(type);
    this.alertTimer = setTimeout(() => this.alertMessage.set(null), 4000);
  }
}
