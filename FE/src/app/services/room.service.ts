import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { ApiResponse } from '../models/auth.models';
import { ExaminationRoom, ExaminationRoomRequest } from '../models/schedule.model';

// Quản lý phòng (Admin): phòng khám, phòng xét nghiệm, phòng chẩn đoán hình ảnh
@Injectable({
  providedIn: 'root'
})
export class RoomService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = 'http://localhost:8080/api/admin/rooms';

  getRooms(): Observable<ApiResponse<ExaminationRoom[]>> {
    return this.http.get<ApiResponse<ExaminationRoom[]>>(this.baseUrl);
  }

  createRoom(request: ExaminationRoomRequest): Observable<ApiResponse<ExaminationRoom>> {
    return this.http.post<ApiResponse<ExaminationRoom>>(this.baseUrl, request);
  }

  updateRoom(id: number, request: ExaminationRoomRequest): Observable<ApiResponse<ExaminationRoom>> {
    return this.http.put<ApiResponse<ExaminationRoom>>(`${this.baseUrl}/${id}`, request);
  }

  deleteRoom(id: number): Observable<ApiResponse<void>> {
    return this.http.delete<ApiResponse<void>>(`${this.baseUrl}/${id}`);
  }
}
