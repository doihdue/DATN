import { Component, OnDestroy, OnInit, inject, signal, computed } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterLink, Router } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { AuthService } from '../../services/auth.service';
import { QueueService } from '../../services/queue.service';
import { NotificationService } from '../../services/notification.service';
import {
  ClinicDisplayBoard,
  MyTicketStatus,
  QueueTicket,
  RoomQueueOverview
} from '../../models/queue.model';

@Component({
  selector: 'app-home',
  standalone: true,
  imports: [CommonModule, RouterLink, FormsModule],
  templateUrl: './home.component.html',
  styleUrl: './home.component.scss'
})
export class HomeComponent implements OnInit, OnDestroy {
  readonly authService = inject(AuthService);
  private readonly queueService = inject(QueueService);
  private readonly notificationService = inject(NotificationService);
  private readonly router = inject(Router);

  // Reactive state signals
  readonly isLoading = signal<boolean>(false);
  readonly isCallingNext = signal<boolean>(false);
  readonly myActiveTicket = signal<MyTicketStatus | null>(null);
  readonly displayBoard = signal<ClinicDisplayBoard[]>([]);
  readonly recentTickets = signal<QueueTicket[]>([]);
  readonly boardError = signal<string | null>(null);
  readonly recentError = signal<string | null>(null);

  // Doctor cockpit state
  activeDoctorRoomId: number | null = null;
  readonly doctorRoomOverview = signal<RoomQueueOverview | null>(null);

  // Formatted current date
  get todayFormatted(): string {
    const now = new Date();
    const days = ['Chủ Nhật', 'Thứ Hai', 'Thứ Ba', 'Thứ Tư', 'Thứ Năm', 'Thứ Sáu', 'Thứ Bảy'];
    const dayName = days[now.getDay()];
    const dateStr = now.toLocaleDateString('vi-VN', {
      day: '2-digit',
      month: '2-digit',
      year: 'numeric'
    });
    return `${dayName}, ${dateStr}`;
  }

  // Current shift label
  get currentShiftLabel(): string {
    const hour = new Date().getHours();
    if (hour >= 7 && hour < 12) {
      return 'Ca Sáng (07:30 - 11:30)';
    } else if (hour >= 12 && hour < 17) {
      return 'Ca Chiều (13:30 - 17:00)';
    } else {
      return 'Trực Ngoài Giờ / Trực Cấp Cứu';
    }
  }

  // Doctor Clinical Statistics (Computed)
  readonly doctorStats = {
    get waitingCount(): number {
      const overview = this.scope.doctorRoomOverview();
      if (overview) return overview.totalWaitingCount ?? overview.waitingTickets?.length ?? 0;
      const board = this.scope.displayBoard();
      const currentRoom = board.find(r => r.roomId === this.scope.activeDoctorRoomId);
      return currentRoom?.waitingCount ?? 0;
    },
    get examiningCount(): number {
      const overview = this.scope.doctorRoomOverview();
      return (overview?.currentExaminingTicket || overview?.currentCalledTicket) ? 1 : 0;
    },
    get completedCount(): number {
      const overview = this.scope.doctorRoomOverview();
      return overview?.totalExaminedCount ?? 0;
    },
    get emergencyCount(): number {
      const overview = this.scope.doctorRoomOverview();
      return overview?.waitingTickets?.filter(t => t.isEmergency).length ?? 0;
    },
    scope: this
  };

  // Staff Intake Statistics (Computed)
  readonly intakeStats = {
    get totalTickets(): number {
      return this.scope.recentTickets().length;
    },
    get waitingCount(): number {
      return this.scope.displayBoard().reduce((sum, r) => sum + (r.waitingCount || 0), 0);
    },
    get completedCount(): number {
      return this.scope.recentTickets().filter(t => t.status === 'COMPLETED').length;
    },
    scope: this
  };

  // Current Ticket being examined or called by the doctor
  readonly doctorCurrentTicket = computed<QueueTicket | null>(() => {
    const overview = this.doctorRoomOverview();
    if (overview?.currentExaminingTicket) return overview.currentExaminingTicket;
    if (overview?.currentCalledTicket) return overview.currentCalledTicket;
    return null;
  });

  // Doctor waiting list
  readonly doctorWaitingList = computed<QueueTicket[]>(() => {
    const overview = this.doctorRoomOverview();
    return overview?.waitingTickets ?? [];
  });

  // Bệnh nhân: tự tải lại phiếu đang chờ để cập nhật vị trí và thời gian chờ dự kiến
  private ticketRefreshTimer: ReturnType<typeof setInterval> | null = null;

  ngOnInit(): void {
    this.refreshData();
    if (this.authService.hasRole('PATIENT')) {
      this.ticketRefreshTimer = setInterval(() => this.refreshMyTicket(), 30000);
    }
  }

  ngOnDestroy(): void {
    if (this.ticketRefreshTimer) clearInterval(this.ticketRefreshTimer);
  }

  private refreshMyTicket(): void {
    const status = this.myActiveTicket()?.status;
    if (status !== 'WAITING' && status !== 'CALLED') return;
    this.queueService.getMyActiveTicket().subscribe({
      next: res => this.myActiveTicket.set(res.success && res.data ? res.data : null),
      error: () => { }
    });
  }

  // Load all initial data based on authenticated role
  refreshData(): void {
    this.isLoading.set(true);
    this.boardError.set(null);
    this.recentError.set(null);

    // 1. Always load Display Board for live clinic room stats
    this.queueService.getDisplayBoard().subscribe({
      next: res => {
        if (res.success && res.data) {
          this.displayBoard.set(res.data);
          this.boardError.set(null);
        } else {
          this.displayBoard.set([]);
        }
        this.isLoading.set(false);
      },
      error: () => {
        this.displayBoard.set([]);
        this.boardError.set('Không tải được dữ liệu');
        this.isLoading.set(false);
      }
    });

    // 1b. Bác sĩ: luôn làm việc tại phòng có ca trực hôm nay của mình
    if (this.authService.hasRole('DOCTOR')) {
      this.queueService.getMyRoomQueue().subscribe({
        next: res => {
          if (res.success && res.data) {
            this.activeDoctorRoomId = res.data.examinationRoomId;
            this.doctorRoomOverview.set(res.data);
          }
        },
        error: () => {
          this.activeDoctorRoomId = null;
          this.doctorRoomOverview.set(null);
        }
      });
    }

    // 2. If Patient, load active ticket today
    if (this.authService.hasRole('PATIENT')) {
      this.queueService.getMyActiveTicket().subscribe({
        next: res => {
          if (res.success && res.data) {
            this.myActiveTicket.set(res.data);
          } else {
            this.myActiveTicket.set(null);
          }
        },
        error: () => {
          // If no active ticket found, leave as null
          this.myActiveTicket.set(null);
        }
      });
    }

    // 3. If Staff, Receptionist or Doctor, load recent tickets
    if (this.authService.hasRole('STAFF') || this.authService.hasRole('DOCTOR') || this.authService.hasRole('ADMIN')) {
      this.queueService.getRecentTicketsToday().subscribe({
        next: res => {
          if (res.success && res.data) {
            this.recentTickets.set(res.data);
            this.recentError.set(null);
          } else {
            this.recentTickets.set([]);
          }
        },
        error: () => {
          this.recentTickets.set([]);
          this.recentError.set('Không tải được dữ liệu');
        }
      });
    }
  }

  private loadDoctorRoomQueue(roomId: number): void {
    this.queueService.getRoomQueue(roomId).subscribe({
      next: res => {
        if (res.success && res.data) {
          this.doctorRoomOverview.set(res.data);
        }
      },
      error: () => {}
    });
  }

  // Doctor calls next patient from homepage
  callNextPatient(): void {
    if (!this.activeDoctorRoomId) {
      this.notificationService.warning('Hôm nay bạn không có ca trực tại phòng khám nào nên không thể gọi số!');
      return;
    }

    this.isCallingNext.set(true);
    this.queueService.callNext(this.activeDoctorRoomId).subscribe({
      next: res => {
        this.isCallingNext.set(false);
        if (res.success && res.data) {
          this.notificationService.success(
            `Đã gọi số: ${res.data.ticketNumber} - Bệnh nhân: ${res.data.patientName}`,
            'Gọi số thành công'
          );
          this.loadDoctorRoomQueue(this.activeDoctorRoomId!);
          this.queueService.getDisplayBoard().subscribe(boardRes => {
            if (boardRes.success && boardRes.data) {
              this.displayBoard.set(boardRes.data);
            }
          });
        }
      },
      error: err => {
        this.isCallingNext.set(false);
        const msg = err?.error?.message || 'Hàng đợi phòng khám hiện không có bệnh nhân nào đang chờ.';
        this.notificationService.warning(msg, 'Không thể gọi số tiếp theo');
      }
    });
  }

  // Mask patient name for HIPAA/Medical privacy on shared monitors
  maskPatientName(name: string): string {
    if (!name) return '';
    const parts = name.trim().split(' ');
    if (parts.length <= 1) return name;
    const lastName = parts[parts.length - 1];
    const firstInitial = parts[0];
    return `${firstInitial} *** ${lastName}`;
  }

  // Calculate patient age from DOB or Year of birth
  getPatientAge(dob?: string, yob?: number): string {
    const currentYear = new Date().getFullYear();
    if (yob) return `${currentYear - yob} tuổi`;
    if (dob) {
      const birthYear = new Date(dob).getFullYear();
      if (!isNaN(birthYear)) return `${currentYear - birthYear} tuổi`;
    }
    return '35 tuổi';
  }

  // Room load status classes
  getRoomLoadClass(waitingCount: number): string {
    if (waitingCount <= 2) return 'load-low';
    if (waitingCount <= 5) return 'load-medium';
    return 'load-high';
  }

  getRoomLoadLabel(waitingCount: number): string {
    if (waitingCount <= 2) return 'Thoáng';
    if (waitingCount <= 5) return 'Vừa phải';
    return 'Đông người';
  }

  getLoadPercentage(waitingCount: number): number {
    const pct = (waitingCount / 10) * 100;
    return Math.min(Math.max(pct, 15), 100);
  }

  // Ticket status utilities for patient view
  getTicketCardClass(status: string): string {
    const s = status?.toUpperCase();
    if (s === 'CALLED') return 'ticket-calling';
    if (s === 'IN_PROGRESS') return 'ticket-in-progress';
    if (s === 'COMPLETED') return 'ticket-completed';
    return 'ticket-waiting';
  }

  getTicketStatusClass(status: string): string {
    const s = status?.toUpperCase();
    if (s === 'CALLED') return 'calling';
    if (s === 'IN_PROGRESS') return 'in-progress';
    if (s === 'COMPLETED') return 'completed';
    return 'waiting';
  }

  getTicketStatusIcon(status: string): string {
    const s = status?.toUpperCase();
    if (s === 'CALLED') return 'bi-megaphone-fill';
    if (s === 'IN_PROGRESS') return 'bi-heart-pulse-fill';
    if (s === 'WAITING_FOR_RESULTS') return 'bi-hourglass-split';
    if (s === 'COMPLETED') return 'bi-check-circle-fill';
    return 'bi-clock-history';
  }

  getTicketStatusText(status: string): string {
    const s = status?.toUpperCase();
    switch (s) {
      case 'WAITING':
        return 'Đang chờ vào khám';
      case 'CALLED':
        return 'Đang được gọi vào phòng';
      case 'IN_PROGRESS':
        return 'Đang trong bàn khám';
      case 'WAITING_FOR_RESULTS':
        return 'Đang chờ xét nghiệm CLS';
      case 'RESULTS_READY':
        return 'Đã có kết quả xét nghiệm';
      case 'COMPLETED':
        return 'Đã hoàn thành khám';
      case 'SKIPPED':
        return 'Tạm hoãn lượt khám';
      case 'CANCELLED':
        return 'Đã hủy phiếu';
      default:
        return 'Đang xếp hàng';
    }
  }

  isStepPassed(status: string, step: number): boolean {
    const s = status?.toUpperCase();
    if (step === 2) {
      return ['IN_PROGRESS', 'WAITING_FOR_RESULTS', 'RESULTS_READY', 'COMPLETED'].includes(s);
    }
    if (step === 3) {
      return ['WAITING_FOR_RESULTS', 'RESULTS_READY', 'COMPLETED'].includes(s);
    }
    if (step === 4) {
      return s === 'COMPLETED';
    }
    return false;
  }
}
