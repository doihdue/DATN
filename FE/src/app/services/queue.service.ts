import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import {
  CheckInRequest,
  ClinicDisplayBoard,
  MyTicketStatus,
  PatientLookup,
  QueueTicket,
  RoomQueueOverview
} from '../models/queue.model';
import { ApiResponse } from '../models/auth.models';

@Injectable({
  providedIn: 'root'
})
export class QueueService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = 'http://localhost:8080/api/queue';

  // Quầy lễ tân cấp số (yêu cầu đăng nhập vai trò lễ tân / admin)
  checkIn(request: CheckInRequest): Observable<ApiResponse<QueueTicket>> {
    return this.http.post<ApiResponse<QueueTicket>>(`${this.baseUrl}/check-in`, request);
  }

  // Bệnh nhân tự lấy số online: server bỏ qua cờ cấp cứu, lịch hẹn, mã bệnh nhân
  selfCheckIn(request: CheckInRequest): Observable<ApiResponse<MyTicketStatus>> {
    return this.http.post<ApiResponse<MyTicketStatus>>(`${this.baseUrl}/self-check-in`, request);
  }

  getDisplayBoard(): Observable<ApiResponse<ClinicDisplayBoard[]>> {
    return this.http.get<ApiResponse<ClinicDisplayBoard[]>>(`${this.baseUrl}/display-board`);
  }

  getMyTicketStatus(ticketNumber: string): Observable<ApiResponse<MyTicketStatus>> {
    return this.http.get<ApiResponse<MyTicketStatus>>(`${this.baseUrl}/my-ticket/${ticketNumber}`);
  }

  // Phiếu hôm nay của tài khoản đang đăng nhập (server tự xác định theo tài khoản)
  getMyActiveTicket(): Observable<ApiResponse<MyTicketStatus>> {
    return this.http.get<ApiResponse<MyTicketStatus>>(`${this.baseUrl}/my-active-ticket`);
  }

  getTicketById(ticketId: number): Observable<ApiResponse<QueueTicket>> {
    return this.http.get<ApiResponse<QueueTicket>>(`${this.baseUrl}/ticket/${ticketId}`);
  }

  getRoomQueue(roomId: number): Observable<ApiResponse<RoomQueueOverview>> {
    return this.http.get<ApiResponse<RoomQueueOverview>>(`${this.baseUrl}/room/${roomId}`);
  }

  // Hàng đợi phòng mà bác sĩ đang đăng nhập có ca trực hôm nay
  getMyRoomQueue(): Observable<ApiResponse<RoomQueueOverview>> {
    return this.http.get<ApiResponse<RoomQueueOverview>>(`${this.baseUrl}/my-room`);
  }

  callNext(roomId: number): Observable<ApiResponse<QueueTicket>> {
    return this.http.post<ApiResponse<QueueTicket>>(`${this.baseUrl}/room/${roomId}/call-next`, {});
  }

  startExamination(ticketId: number): Observable<ApiResponse<QueueTicket>> {
    return this.http.post<ApiResponse<QueueTicket>>(`${this.baseUrl}/ticket/${ticketId}/start`, {});
  }

  skipTicket(ticketId: number): Observable<ApiResponse<QueueTicket>> {
    return this.http.post<ApiResponse<QueueTicket>>(`${this.baseUrl}/ticket/${ticketId}/skip`, {});
  }

  recallTicket(ticketId: number): Observable<ApiResponse<QueueTicket>> {
    return this.http.post<ApiResponse<QueueTicket>>(`${this.baseUrl}/ticket/${ticketId}/recall`, {});
  }

  // Lễ tân đưa số nhỡ lượt (người bệnh đã quay lại) trở lại hàng đợi
  requeueTicket(ticketId: number): Observable<ApiResponse<QueueTicket>> {
    return this.http.post<ApiResponse<QueueTicket>>(`${this.baseUrl}/ticket/${ticketId}/requeue`, {});
  }

  setEmergency(ticketId: number): Observable<ApiResponse<QueueTicket>> {
    return this.http.post<ApiResponse<QueueTicket>>(`${this.baseUrl}/ticket/${ticketId}/emergency`, {});
  }

  // Huỷ ưu tiên cấp cứu (bấm nhầm / đánh giá lại), bắt buộc có lý do
  cancelEmergency(ticketId: number, reason: string): Observable<ApiResponse<QueueTicket>> {
    return this.http.post<ApiResponse<QueueTicket>>(`${this.baseUrl}/ticket/${ticketId}/emergency/cancel`, null,
      { params: { reason: reason.trim() } });
  }

  transferTicket(ticketId: number, targetRoomId: number, reason?: string): Observable<ApiResponse<QueueTicket>> {
    const params: Record<string, string | number> = { targetRoomId };
    if (reason && reason.trim()) params['reason'] = reason.trim();
    return this.http.post<ApiResponse<QueueTicket>>(`${this.baseUrl}/ticket/${ticketId}/transfer`, null, { params });
  }

  cancelTicket(ticketId: number, reason?: string): Observable<ApiResponse<QueueTicket>> {
    const params: Record<string, string> = {};
    if (reason && reason.trim()) params['reason'] = reason.trim();
    return this.http.post<ApiResponse<QueueTicket>>(`${this.baseUrl}/ticket/${ticketId}/cancel`, null, { params });
  }

  getRecentTicketsToday(): Observable<ApiResponse<QueueTicket[]>> {
    return this.http.get<ApiResponse<QueueTicket[]>>(`${this.baseUrl}/recent-today`);
  }

  lookupPatient(keyword: string): Observable<ApiResponse<PatientLookup[]>> {
    return this.http.get<ApiResponse<PatientLookup[]>>(`${this.baseUrl}/patient-lookup`, {
      params: { keyword }
    });
  }
}

