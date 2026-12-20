import { Routes } from '@angular/router';
import { HomeComponent } from './pages/home/home.component';
import { LoginComponent } from './pages/login/login.component';
import { RegisterComponent } from './pages/register/register.component';
import { ForgotPasswordComponent } from './pages/forgot-password/forgot-password.component';
import { SpecialtiesComponent } from './pages/specialties/specialties.component';
import { RoomsComponent } from './pages/rooms/rooms.component';
import { SchedulesComponent } from './pages/schedules/schedules.component';
import { QueueControlComponent } from './pages/queue-control/queue-control.component';
import { QueueDisplayComponent } from './pages/queue-display/queue-display.component';
import { QueueTrackingComponent } from './pages/queue-tracking/queue-tracking.component';
import { DoctorExaminationComponent } from './pages/doctor-examination/doctor-examination.component';
import { MedicinesComponent } from './pages/medicines/medicines.component';
import { CheckInComponent } from './pages/check-in/check-in.component';
import { DashboardComponent } from './pages/dashboard/dashboard.component';
import { BookAppointmentComponent } from './pages/book-appointment/book-appointment.component';
import { MyAppointmentsComponent } from './pages/my-appointments/my-appointments.component';
import { AppointmentManagementComponent } from './pages/appointment-management/appointment-management.component';
import { DoctorsComponent } from './pages/doctors/doctors.component';
import { StaffComponent } from './pages/staff/staff.component';
import { LabTechniciansComponent } from './pages/lab-technicians/lab-technicians.component';
import { LabManagementComponent } from './pages/lab-management/lab-management.component';
import { LabServicesComponent } from './pages/lab-services/lab-services.component';
import { DoctorHistoryComponent } from './pages/doctor-history/doctor-history.component';
import { PatientsComponent } from './pages/patients/patients.component';
import { ProfileComponent } from './pages/profile/profile.component';
import { authGuard, roleGuard, patientOrGuestGuard, receptionistGuard, labTechGuard } from './guards/auth.guard';

export const routes: Routes = [
  // Trang chủ - ai cũng vào được
  { path: '', component: HomeComponent, title: 'MedQueue - Trang chủ' },
  { path: 'login', component: LoginComponent, title: 'Đăng nhập - MedQueue' },
  { path: 'register', component: RegisterComponent, title: 'Đăng ký hồ sơ khám - MedQueue' },
  { path: 'forgot-password', component: ForgotPasswordComponent, title: 'Quên mật khẩu - MedQueue' },
  {
    path: 'profile',
    component: ProfileComponent,
    title: 'Hồ sơ cá nhân & Đổi mật khẩu - MedQueue',
    canActivate: [authGuard]
  },

  // ========================
  // ADMIN - Quản trị hệ thống
  // ========================
  {
    path: 'dashboard',
    component: DashboardComponent,
    title: 'Dashboard - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  { path: 'admin', redirectTo: 'dashboard', pathMatch: 'full' },
  { path: 'admin/dashboard', redirectTo: 'dashboard' },
  {
    path: 'admin/specialties',
    component: SpecialtiesComponent,
    title: 'Quản lý Chuyên khoa - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  {
    path: 'admin/rooms',
    component: RoomsComponent,
    title: 'Quản lý phòng - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  {
    path: 'admin/doctors',
    component: DoctorsComponent,
    title: 'Quản lý Bác sĩ - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  {
    path: 'admin/staff',
    component: StaffComponent,
    title: 'Quản lý Lễ tân - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  {
    path: 'admin/lab-technicians',
    component: LabTechniciansComponent,
    title: 'Quản lý Kỹ thuật viên - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  {
    path: 'admin/lab-techs',
    redirectTo: 'admin/lab-technicians'
  },
  {
    path: 'admin/patients',
    component: PatientsComponent,
    title: 'Quản lý Bệnh nhân - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  {
    path: 'admin/personnel',
    redirectTo: 'admin/doctors',
    pathMatch: 'full'
  },
  {
    path: 'admin/medicines',
    redirectTo: 'admin/medicines/list',
    pathMatch: 'full'
  },
  {
    path: 'admin/medicines/list',
    component: MedicinesComponent,
    title: 'Kho Thuốc & Biệt Dược - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  {
    path: 'admin/medicines/categories',
    component: MedicinesComponent,
    title: 'Nhóm & Danh Mục Thuốc - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  {
    path: 'admin/schedules',
    redirectTo: 'admin/schedules/doctors',
    pathMatch: 'full'
  },
  {
    path: 'admin/schedules/doctors',
    component: SchedulesComponent,
    title: 'Lịch trực Bác sĩ - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  {
    path: 'admin/schedules/technicians',
    component: SchedulesComponent,
    title: 'Lịch trực Kỹ thuật viên - MedQueue',
    canActivate: [roleGuard(['ADMIN'])]
  },
  {
    path: 'admin/schedules/techs',
    redirectTo: 'admin/schedules/technicians'
  },

  // ========================
  // DOCTOR - Bác sĩ khám bệnh
  // ========================
  {
    path: 'doctor/examination',
    component: DoctorExaminationComponent,
    title: 'Bàn Khám Bệnh & Kê Đơn - MedQueue',
    canActivate: [roleGuard(['DOCTOR'])]
  },
  {
    path: 'doctor/examination/:ticketId',
    component: DoctorExaminationComponent,
    title: 'Bàn Khám Bệnh & Kê Đơn - MedQueue',
    canActivate: [roleGuard(['DOCTOR'])]
  },
  {
    path: 'doctor/calling',
    component: QueueControlComponent,
    title: 'Gọi khám bệnh - MedQueue',
    canActivate: [roleGuard(['DOCTOR'])]
  },
  {
    path: 'doctor/history',
    component: DoctorHistoryComponent,
    title: 'Lịch Sử Ca Khám Bệnh - MedQueue',
    canActivate: [roleGuard(['DOCTOR'])]
  },
  {
    path: 'doctor/medicines',
    component: MedicinesComponent,
    title: 'Tra Cứu Danh Mục Thuốc - MedQueue',
    canActivate: [roleGuard(['DOCTOR'])]
  },
  {
    path: 'doctor/schedule',
    component: SchedulesComponent,
    title: 'Lịch trực Bác sĩ - MedQueue',
    canActivate: [roleGuard(['DOCTOR'])]
  },

  // ========================
  // STAFF - Lễ tân tiếp đón (CHỈ LỄ TÂN, KTV Xét nghiệm vào /lab)
  // ========================
  {
    path: 'staff/check-in',
    component: CheckInComponent,
    title: 'Tiếp đón & Cấp số - MedQueue',
    canActivate: [receptionistGuard]
  },
  {
    path: 'staff/queue',
    component: QueueControlComponent,
    title: 'Bàn Điều phối Hàng đợi - MedQueue',
    canActivate: [receptionistGuard]
  },

  // ========================
  // LAB - Phòng Xét Nghiệm & Cận Lâm Sàng
  // ========================
  {
    path: 'lab',
    component: LabManagementComponent,
    title: 'Phòng Xét Nghiệm & Cận Lâm Sàng - MedQueue',
    canActivate: [labTechGuard]
  },
  {
    path: 'lab/my-shifts',
    component: SchedulesComponent,
    title: 'Ca trực của tôi - MedQueue',
    canActivate: [labTechGuard]
  },
  {
    path: 'lab/services',
    component: LabServicesComponent,
    title: 'Danh Mục Xét Nghiệm & Chỉ Số Chuẩn - MedQueue',
    canActivate: [roleGuard(['ADMIN', 'DOCTOR', 'STAFF', 'LAB_TECH'])]
  },
  {
    path: 'staff/appointments',
    component: AppointmentManagementComponent,
    title: 'Quản lý lịch hẹn - MedQueue',
    canActivate: [roleGuard(['STAFF'])]
  },

  // ========================
  // PATIENT & Công khai
  // ========================
  // Bảng TV công khai - ai cũng xem được
  { path: 'queue', component: QueueDisplayComponent, title: 'Bảng gọi số TV Sảnh chờ - MedQueue' },

  // Tra cứu & Lấy số: Chỉ Patient hoặc Khách (nhân viên y tế bị redirect về bàn làm việc)
  {
    path: 'queue/tracking',
    component: QueueTrackingComponent,
    title: 'Tra cứu phiếu khám - MedQueue',
    canActivate: [patientOrGuestGuard]
  },
  // Đặt lịch khám online: khách xem được ca trống, đặt lịch cần đăng nhập bệnh nhân
  {
    path: 'booking',
    component: BookAppointmentComponent,
    title: 'Đặt lịch khám - MedQueue',
    canActivate: [patientOrGuestGuard]
  },
  {
    path: 'my-appointments',
    component: MyAppointmentsComponent,
    title: 'Lịch hẹn của tôi - MedQueue',
    canActivate: [roleGuard(['PATIENT'])]
  },
  {
    path: 'my-tickets',
    component: QueueTrackingComponent,
    title: 'Phiếu khám của tôi - MedQueue',
    canActivate: [roleGuard(['PATIENT'])]
  },

  { path: '**', redirectTo: '' }
];
