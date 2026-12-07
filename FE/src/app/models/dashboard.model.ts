export interface DailyStat {
  date: string;
  dayOfWeek: string;
  totalTickets: number;
  completedExaminations: number;
  avgWaitingMinutes: number;
}

export interface RoomStat {
  roomId: number;
  roomNumber: string;
  roomName: string;
  floor: number;
  activeDoctorName: string;
  specialtyName: string;
  totalTickets: number;
  completedCount: number;
  waitingCount: number;
  avgWaitingMinutes: number;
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
  period: 'TODAY' | 'WEEK' | 'MONTH';
  fromDate: string;
  toDate: string;

  // Lượt khám
  totalTickets: number;
  totalExaminationsCompleted: number;
  todayTickets: number;
  todayCompleted: number;

  // Thời gian chờ trung bình
  avgWaitingMinutes: number;
  waitTimeAssessment: 'EXCELLENT' | 'NORMAL' | 'HIGH';
  waitPredictionAccuracy?: WaitPredictionAccuracy;

  // Lịch hẹn & Huỷ lịch
  totalAppointments: number;
  confirmedAppointments: number;
  completedAppointments: number;
  cancelledAppointments: number;
  cancellationRate: number; // %

  // Phân bổ trạng thái
  statusDistribution: Record<string, number>;

  // Thống kê theo ngày & theo phòng
  dailyStats: DailyStat[];
  roomStats: RoomStat[];
}
