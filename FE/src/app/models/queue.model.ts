export interface QueueTicket {
  id: number;
  patientId?: number;
  ticketNumber: string;
  ticketDate: string;
  patientName: string;
  patientPhone: string;
  patientYearOfBirth?: number;
  patientDob?: string;
  patientGender?: string;
  isEmergency: boolean;
  hasAppointment: boolean;
  priorityScore: number;
  status: 'WAITING' | 'CALLED' | 'IN_PROGRESS' | 'WAITING_FOR_RESULTS' | 'RESULTS_READY' | 'COMPLETED' | 'SKIPPED' | 'CANCELLED';
  checkInTime: string;
  callTime?: string;
  startTime?: string;
  endTime?: string;
  // Vé đang chờ: số phút còn phải chờ tính tại thời điểm tải; vé khác: dự đoán lúc lấy số
  estimatedWaitingMinutes: number;
  expectedCallTime?: string;
  initialEstimatedWaitingMinutes?: number;
  actualWaitingMinutes?: number;
  notes?: string;

  examinationRoomId: number;
  roomNumber: string;
  roomName: string;

  doctorId?: number;
  doctorName?: string;
  specialtyName?: string;
}

export interface CheckInRequest {
  patientId?: number;
  patientName: string;
  patientPhone: string;
  patientDob?: string;
  patientYearOfBirth?: number;
  patientGender?: string;
  examinationRoomId: number;
  doctorId?: number;
  appointmentId?: number;
  isEmergency?: boolean;
  // Lấy số online cho chính chủ tài khoản bệnh nhân đang đăng nhập
  forSelf?: boolean;
  notes?: string;
}

export interface RoomQueueOverview {
  examinationRoomId: number;
  roomNumber: string;
  roomName: string;
  floor: number;
  doctorId?: number;
  doctorName?: string;
  specialtyName?: string;

  currentExaminingTicket?: QueueTicket;
  currentCalledTicket?: QueueTicket;
  waitingTickets: QueueTicket[];
  resultsReadyTickets?: QueueTicket[];
  waitingForResultsTickets?: QueueTicket[];
  skippedTickets: QueueTicket[];
  completedTickets: QueueTicket[];

  totalWaitingCount: number;
  totalExaminedCount: number;
  estimatedWaitMinutes: number;
}

export interface ClinicDisplayBoard {
  roomId: number;
  roomNumber: string;
  roomName: string;
  floor: number;
  doctorName: string;
  specialtyName: string;
  currentExaminingTicketNumber: string;
  currentExaminingPatientName: string;
  currentCalledTicketNumber: string;
  currentCalledPatientName: string;
  upcomingTicketNumbers: string[];
  waitingCount: number;
}

export interface MyTicketStatus {
  ticketNumber: string;
  ticketDate: string;
  patientName: string;
  status: string;
  priorityScore: number;
  roomId: number;
  roomNumber: string;
  roomName: string;
  floor: number;
  doctorName: string;
  specialtyName: string;
  checkInTime: string;
  callTime?: string;
  positionInQueue: number;
  waitingAheadCount: number;
  estimatedWaitingMinutes: number;
  expectedCallTime?: string; // Giờ dự kiến được gọi (HH:mm:ss)
}

export interface PatientLookup {
  id: number;
  fullName: string;
  phoneNumber?: string;
  dateOfBirth?: string;
  gender?: string;
  nationalId?: string;
  address?: string;
  bloodGroup?: string;
  allergies?: string;
  emergencyContactName?: string;
  emergencyContactPhone?: string;
}
