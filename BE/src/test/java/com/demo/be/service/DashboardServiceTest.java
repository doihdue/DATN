package com.demo.be.service;

import com.demo.be.dto.dashboard.DashboardOverviewResponse;
import com.demo.be.model.Appointment;
import com.demo.be.model.Doctor;
import com.demo.be.model.ExaminationRoom;
import com.demo.be.model.QueueTicket;
import com.demo.be.model.WorkSchedule;
import com.demo.be.repository.AppointmentRepository;
import com.demo.be.repository.ExaminationRoomRepository;
import com.demo.be.repository.QueueTicketRepository;
import com.demo.be.repository.WorkScheduleRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DashboardServiceTest {

    private static QueueTicket ticket(LocalTime checkIn, LocalTime call, Integer estimated) {
        return QueueTicket.builder().status("WAITING")
                .checkInTime(checkIn).callTime(call).estimatedWaitingMinutes(estimated).build();
    }

    @Test
    void thoiGianChoTrungBinh_chiTinhSoThucDo_khongTronSoUocTinh() {
        List<QueueTicket> tickets = List.of(
                ticket(LocalTime.of(8, 0), LocalTime.of(8, 10), 30),   // thực tế 10 phút
                ticket(LocalTime.of(8, 5), LocalTime.of(8, 35), 5),    // thực tế 30 phút
                ticket(LocalTime.of(8, 20), null, 90));                // chưa được gọi: bỏ qua

        assertThat(DashboardService.calculateAverageWaitMinutes(tickets)).isEqualTo(20.0);
    }

    @Test
    void thoiGianChoTrungBinh_chiCoSoUocTinh_traVeNull() {
        List<QueueTicket> tickets = List.of(ticket(LocalTime.of(8, 0), null, 25));

        assertThat(DashboardService.calculateAverageWaitMinutes(tickets)).isNull();
    }

    @Test
    void xemMotNgayCuThe_chiThongKeNgayDo() {
        LocalDate day = LocalDate.now().minusDays(40);
        QueueTicketRepository tickets = mock(QueueTicketRepository.class);
        AppointmentRepository appointments = mock(AppointmentRepository.class);
        ExaminationRoomRepository rooms = mock(ExaminationRoomRepository.class);
        WorkScheduleRepository schedules = mock(WorkScheduleRepository.class);
        ExaminationRoom room = ExaminationRoom.builder().id(1L).build();
        when(rooms.findExamRooms()).thenReturn(List.of(room));
        when(schedules.findByWorkDate(day)).thenReturn(List.of(
                WorkSchedule.builder().examinationRoom(room).startTime(LocalTime.of(13, 0))
                        .doctor(Doctor.builder().fullName("BS B").build()).build(),
                WorkSchedule.builder().examinationRoom(room).startTime(LocalTime.of(7, 0))
                        .doctor(Doctor.builder().fullName("BS A").build()).build()));
        when(tickets.findByTicketDateBetween(day, day)).thenReturn(List.of(
                QueueTicket.builder().ticketDate(day).status("COMPLETED").examinationRoom(room).build(),
                QueueTicket.builder().ticketDate(day).status("SKIPPED").examinationRoom(room).build(),
                QueueTicket.builder().ticketDate(day).status("WAITING").examinationRoom(room).build()));
        when(appointments.findByAppointmentDateBetween(day, day)).thenReturn(List.of(
                Appointment.builder().appointmentDate(day).status("CANCELLED").build(),
                Appointment.builder().appointmentDate(day).status("NO_SHOW").build()));

        DashboardOverviewResponse res = new DashboardService(tickets, appointments, rooms, schedules)
                .getOverview("WEEK", null, day);

        assertThat(res.getPeriod()).isEqualTo("DAY");
        assertThat(res.getDailyStats()).singleElement().satisfies(d -> {
            assertThat(d.getDate()).isEqualTo(day);
            assertThat(d.getTotalTickets()).isEqualTo(3);
            assertThat(d.getCompletedExaminations()).isEqualTo(1);
            assertThat(d.getMissedTickets()).isEqualTo(1);
            assertThat(d.getTotalAppointments()).isEqualTo(2);
            assertThat(d.getCancelledAppointments()).isEqualTo(1);
            assertThat(d.getNoShowAppointments()).isEqualTo(1);
        });
        assertThat(res.getRoomStats()).singleElement().satisfies(r -> {
            assertThat(r.getActiveDoctorName()).isEqualTo("BS A, BS B");
            assertThat(r.getWaitingCount()).isEqualTo(1);
        });
    }

    @Test
    void tyLeQuaHen_tinhTrenSoLichDaDenHan() {
        // 2 quá hẹn trên 8 lịch đã đến hạn = 25%, dù tổng số lịch (kể cả huỷ, chưa tới giờ) lớn hơn nhiều
        assertThat(DashboardService.calculateNoShowRate(2, 8)).isEqualTo(25.0);
        assertThat(DashboardService.calculateNoShowRate(0, 0)).isEqualTo(0.0);
    }
}
