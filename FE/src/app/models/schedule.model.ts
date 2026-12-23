export interface ExaminationRoom {
  id: number;
  roomNumber: string;
  roomName: string;
  floor: number;
  roomType?: RoomType;
  // Phòng đã có lịch trực / ca trực / vé khám: không đổi loại, không xoá được
  inUse?: boolean;
}

export type RoomType = 'KHAM' | 'XET_NGHIEM' | 'CHAN_DOAN_HINH_ANH';

export interface ExaminationRoomRequest {
  roomNumber: string;
  roomName?: string;
  floor?: number | null;
  roomType: RoomType;
}

// Ca trực của KTV tại phòng cận lâm sàng
export interface StaffShift {
  id: number;
  employeeId: number;
  employeeName: string;
  employeeCode?: string;
  department: string;
  roomId: number;
  roomNumber: string;
  roomName: string;
  workDate: string;
  shiftType: string;
  startTime: string;
  endTime: string;
  notes?: string;
}

export interface StaffShiftRequest {
  employeeId: number;
  roomId: number;
  workDate: string;
  shiftType: string;
  startTime: string;
  endTime: string;
  notes?: string;
}

export interface BatchStaffShiftRequest {
  employeeId: number;
  roomId: number;
  workDates: string[];
  shiftType?: string;
  startTime: string;
  endTime: string;
  notes?: string;
}

export interface BatchStaffShiftResponse {
  totalRequested: number;
  successCount: number;
  conflictCount: number;
  createdShifts: StaffShift[];
  conflictMessages: string[];
}

export interface LabTech {
  id: number;
  fullName: string;
  employeeCode?: string;
  department: string;
}

export interface WorkSchedule {
  id: number;
  workDate: string;
  shiftType: string;
  startTime: string;
  endTime: string;
  maxPatients: number;
  currentBookedCount: number;
  remainingSlots: number;
  status: 'AVAILABLE' | 'FULL' | 'CANCELLED';

  doctorId: number;
  doctorName: string;
  academicTitle: string;
  specialtyId: number;
  specialtyName: string;

  examinationRoomId: number;
  roomNumber: string;
  roomName: string;
  floor: number;
}

export interface WorkScheduleRequest {
  doctorId: number;
  examinationRoomId: number;
  workDate: string;
  shiftType?: string;
  startTime: string;
  endTime: string;
  maxPatients: number;
}

export interface BatchWorkScheduleRequest {
  doctorId: number;
  examinationRoomId: number;
  workDates: string[]; // Các ngày chọn trên lịch tháng của bác sĩ
  shiftType?: string;
  startTime: string;
  endTime: string;
  maxPatients: number;
}

export interface BatchWorkScheduleResponse {
  totalRequested: number;
  successCount: number;
  conflictCount: number;
  createdSchedules: WorkSchedule[];
  conflictMessages: string[];
}

// Độ phủ một ca chuẩn (Sáng / Chiều / Tối / Đêm) của một ngày trên toàn phòng khám
export interface ShiftCoverage {
  date: string;
  shiftType: string;
  shiftLabel: string;
  startTime: string;
  endTime: string;
  covered: boolean;
  doctorNames: string[];
  gaps: string[];
}

// Số giờ đã xếp của một bác sĩ trong tuần (giới hạn 48 giờ/tuần)
export interface DoctorWorkload {
  doctorId: number;
  doctorName: string;
  weekStart: string;
  weekEnd: string;
  hours: number;
  maxHours: number;
}
