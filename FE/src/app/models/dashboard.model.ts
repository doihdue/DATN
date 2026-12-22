export interface DailyStat {
  date: string;
  dayOfWeek: string;
  totalTickets: number;
  completedExaminations: number;
  missedTickets: number; // nhỡ lượt hoặc đã huỷ
  avgWaitingMinutes: number | null; // null = chưa có dữ liệu
  totalAppointments: number;
  cancelledAppointments: number;
  noShowAppointments: number;
}

export interface RoomStat {
  roomId: number;
  roomNumber: string;
  roomName: string;
  floor: number;
  activeDoctorName: string;
  specialtyName: string | null; // chuyên khoa của bác sĩ đang trực; null nếu không có ca đang diễn ra
  totalTickets: number;
  completedCount: number;
  waitingCount: number;
  avgWaitingMinutes: number | null; // null = chưa có dữ liệu
  utilizationRate: number;
}

// Độ chính xác dự đoán thời gian chờ (dự đoán lúc lấy số so với thời gian chờ thực tế)
export interface WaitPredictionAccuracy {
  sampleCount: number;
  meanAbsoluteError: number;          // phút
  baselineMeanAbsoluteError?: number; // phút, công thức cũ: số người chờ × thời gian khám cấu hình
  meanError: number;                  // > 0: dự đoán dư
  toleranceMinutes: number;
  withinToleranceRate: number;        // %
}

export interface DashboardOverview {
  period: 'TODAY' | 'WEEK' | 'MONTH' | 'DAY';
  fromDate: string;
  toDate: string;

  // Lượt khám
  totalTickets: number;
  totalExaminationsCompleted: number;
  todayTickets: number;
  todayCompleted: number;

  // Thời gian chờ trung bình
  avgWaitingMinutes: number | null; // null = chưa có dữ liệu
  waitTimeAssessment: 'EXCELLENT' | 'NORMAL' | 'HIGH' | null;
  waitPredictionAccuracy?: WaitPredictionAccuracy;

  // Lịch hẹn & Huỷ lịch
  totalAppointments: number;
  confirmedAppointments: number;
  completedAppointments: number;
  cancelledAppointments: number;
  cancellationRate: number; // %
  noShowAppointments: number;
  noShowRate: number; // % trên số lịch đã đến hạn
  dueAppointments: number; // lịch đã đến hạn (đã đến khám hoặc quá hẹn)

  // Phân bổ trạng thái
  statusDistribution: Record<string, number>;

  // Thống kê theo ngày & theo phòng
  dailyStats: DailyStat[];
  roomStats: RoomStat[];
}
